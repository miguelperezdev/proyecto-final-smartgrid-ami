package co.edu.icesi.ami.distribuida.mensajeria;

import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.EstadisticaCola;
import co.edu.icesi.ami.contrato.IMessageConsumer;
import co.edu.icesi.ami.contrato.IRecepcionDatagramas;
import co.edu.icesi.ami.contrato.Mensaje;
import co.edu.icesi.ami.contrato.ResultadoAck;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.ingesta.ValidadorDatagrama;
import co.edu.icesi.ami.distribuida.metricas.RegistroMetricas;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Componente MessageQueue del nodo 2 (broker de colas durables).
 *
 * <ul>
 * <li>Cara del productor: {@link IRecepcionDatagramas} (el IMessageProducer del diagrama). Valida el datagrama, lo
 *     guarda en el diario de la cola que le toca y responde el ACK solo cuando ya esta en disco (receptor
 *     confiable: lo confirmado no se pierde si el proceso cae).</li>
 * <li>Cara del consumidor: {@link IMessageConsumer}. Los IngestWorker toman lotes como consumidores competitivos.</li>
 * </ul>
 * Colas: {@code eventos-criticos} (LAST_GASP y TAMPER, con prioridad al consumir), {@code telemetria} y
 * {@code mensajes-muertos} (lo que fallo demasiadas veces).
 */
public final class MessageQueue implements AutoCloseable {

    public static final String COLA_CRITICOS = "eventos-criticos";
    public static final String COLA_TELEMETRIA = "telemetria";
    public static final String COLA_MUERTOS = "mensajes-muertos";

    private final ColaDurable criticos;
    private final ColaDurable telemetria;
    private final ColaDurable muertos;
    private final Map<String, ColaDurable> porNombre;
    private final ValidadorDatagrama validador;
    private final RegistroMetricas metricas;
    private final ScheduledExecutorService vigilante;

    public MessageQueue(Configuracion cfg, ValidadorDatagrama validador, RegistroMetricas metricas)
            throws IOException {
        this.validador = validador;
        this.metricas = metricas;
        var dir = cfg.ruta("ingesta.cola.directorio", "datos/cola");
        boolean fsync = cfg.booleano("ingesta.cola.fsync", true);
        long plazoMs = cfg.largo("ingesta.cola.plazo_proceso_ms", 30_000);
        int maxReintentos = cfg.entero("ingesta.cola.max_reintentos", 5);
        int capacidad = cfg.entero("ingesta.cola.capacidad", 2_000_000);
        this.muertos = new ColaDurable(COLA_MUERTOS, dir, fsync, plazoMs, maxReintentos, Integer.MAX_VALUE, null);
        this.criticos = new ColaDurable(COLA_CRITICOS, dir, fsync, plazoMs, maxReintentos, capacidad, muertos);
        this.telemetria = new ColaDurable(COLA_TELEMETRIA, dir, fsync, plazoMs, maxReintentos, capacidad, muertos);
        this.porNombre = Map.of(COLA_CRITICOS, criticos, COLA_TELEMETRIA, telemetria, COLA_MUERTOS, muertos);
        this.vigilante = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "cola-vigilante");
            t.setDaemon(true);
            return t;
        });
        vigilante.scheduleWithFixedDelay(() -> {
            criticos.recuperarVencidos();
            telemetria.recuperarVencidos();
        }, 1, 1, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ cara del productor

    /** Servant de IRecepcionDatagramas: el punto de entrada de todos los productores. */
    public IRecepcionDatagramas productor() {
        return new IRecepcionDatagramas() {
            @Override
            public Ack enviar(Datagrama d, Current current) {
                return recibir(new Datagrama[] {d})[0];
            }

            @Override
            public Ack[] enviarLote(Datagrama[] lote, Current current) {
                return recibir(lote);
            }
        };
    }

    private Ack[] recibir(Datagrama[] lote) {
        long t0 = System.nanoTime();
        long recibido = System.currentTimeMillis();
        Ack[] acks = new Ack[lote.length];
        List<Datagrama> aCriticos = new ArrayList<>();
        List<Datagrama> aTelemetria = new ArrayList<>();
        List<Integer> posiciones = new ArrayList<>();
        for (int i = 0; i < lote.length; i++) {
            Datagrama d = lote[i];
            Optional<String> error = validar(d);
            if (error.isPresent()) {
                acks[i] = new Ack(ResultadoAck.Rechazado, error.get(), System.currentTimeMillis());
                continue;
            }
            posiciones.add(i);
            (Convertidores.esCritico(d) ? aCriticos : aTelemetria).add(d);
        }
        try {
            long seqCriticos = aCriticos.isEmpty() ? 0 : criticos.encolar(aCriticos);
            long seqTelemetria = aTelemetria.isEmpty() ? 0 : telemetria.encolar(aTelemetria);
            // Una sola espera de durabilidad por llamada: el ACK sale cuando todo el lote esta en disco.
            if (!aCriticos.isEmpty()) {
                criticos.esperarDurable(seqCriticos);
            }
            if (!aTelemetria.isEmpty()) {
                telemetria.esperarDurable(seqTelemetria);
            }
            long ahora = System.currentTimeMillis();
            for (int i : posiciones) {
                acks[i] = new Ack(ResultadoAck.Aceptado, "", ahora);
            }
        } catch (IOException e) {
            String motivo = e instanceof ColaDurable.ColaLlenaException ? e.getMessage()
                    : "no se pudo guardar en la cola: " + e.getMessage();
            Log.error("MessageQueue: %s", motivo);
            for (int i : posiciones) {
                acks[i] = new Ack(ResultadoAck.Rechazado, motivo, System.currentTimeMillis());
            }
        }
        long nanosPorDatagrama = (System.nanoTime() - t0) / Math.max(1, lote.length);
        for (int i = 0; i < lote.length; i++) {
            RegistroMetricas.Resultado r = acks[i].resultado == ResultadoAck.Aceptado
                    ? RegistroMetricas.Resultado.ACEPTADO : RegistroMetricas.Resultado.RECHAZADO;
            metricas.registrar(recibido, lote[i].meterId == null ? "" : lote[i].meterId,
                    lote[i].eventCode == null ? "?" : Convertidores.aDominio(lote[i].eventCode).name(), r,
                    nanosPorDatagrama);
        }
        return acks;
    }

    private Optional<String> validar(Datagrama d) {
        try {
            return validador.validar(Convertidores.aLectura(d));
        } catch (RuntimeException e) {
            return Optional.of(e.getMessage());
        }
    }

    // ------------------------------------------------------------------ cara del consumidor

    /** Servant de IMessageConsumer: lo usan los IngestWorker, locales o remotos. */
    public IMessageConsumer consumidor() {
        return new IMessageConsumer() {
            @Override
            public Mensaje[] tomar(String cola, int max, int esperaMs, Current current) {
                return cola(cola).tomar(max, esperaMs).toArray(new Mensaje[0]);
            }

            @Override
            public void confirmar(String cola, long[] ids, Current current) {
                cola(cola).confirmar(ids);
            }

            @Override
            public void rechazar(String cola, long[] ids, String motivo, Current current) {
                cola(cola).rechazar(ids, motivo);
            }

            @Override
            public EstadisticaCola[] estadisticas(Current current) {
                return new EstadisticaCola[] {estadistica(criticos), estadistica(telemetria),
                        estadistica(muertos)};
            }
        };
    }

    private ColaDurable cola(String nombre) {
        ColaDurable c = porNombre.get(nombre);
        if (c == null) {
            throw new IllegalArgumentException("Cola desconocida: " + nombre);
        }
        return c;
    }

    private static EstadisticaCola estadistica(ColaDurable c) {
        return new EstadisticaCola(c.nombre, c.encolados.sum(), c.pendientes(), c.enProceso(), c.confirmados.sum(),
                c.reintentados.sum(), c.muertosTotal.sum());
    }

    public long pendientes() {
        return criticos.pendientes() + telemetria.pendientes();
    }

    public long muertos() {
        return muertos.pendientes();
    }

    @Override
    public void close() throws IOException {
        vigilante.shutdownNow();
        criticos.close();
        telemetria.close();
        muertos.close();
    }
}
