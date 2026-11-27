package co.edu.icesi.ami.distribuida.ingesta;

import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.IEventProcessorPrx;
import co.edu.icesi.ami.contrato.IMessageConsumerPrx;
import co.edu.icesi.ami.contrato.Mensaje;
import co.edu.icesi.ami.contrato.ResultadoAck;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.mensajeria.MessageQueue;
import co.edu.icesi.ami.distribuida.metricas.RegistroMetricas;
import co.edu.icesi.ami.distribuida.util.Log;
import java.util.ArrayList;
import java.util.List;

/**
 * Componente IngestWorker {1..N}: consumidor competitivo de la cola.
 *
 * Receptor confiable: confirma el mensaje a la cola solo despues de guardarlo y procesarlo. Si algo falla lo
 * rechaza y la cola lo reentrega (tras varios fallos va a la cola de mensajes muertos). Como la entrega es al
 * menos una vez, la persistencia es idempotente y las lecturas ya guardadas no se cuentan dos veces.
 *
 * Los eventos criticos se consumen primero (prioridad de la cola eventos-criticos). Ademas hay un worker dedicado
 * solo a esa cola: sin el, un critico que llega cuando no hay telemetria esperaria a que los demas terminaran de
 * esperarla (hasta espera_cola_ms).
 *
 * prefetch es un maximo: cada worker toma lo que haya pendiente, asi que con poca carga los lotes son pequenos (poca
 * latencia) y con mucha carga crecen solos (mas throughput).
 */
public final class IngestWorker implements Runnable {

    private final String nombre;
    private final IMessageConsumerPrx cola;
    private final IPersistReceptor persistencia;
    private final IEventProcessorPrx procesador;
    private final RegistroMetricas metricas;
    private final int prefetch;
    private final int esperaMs;
    private final boolean soloCriticos;
    private volatile boolean activo = true;

    public IngestWorker(String nombre, IMessageConsumerPrx cola, IPersistReceptor persistencia,
            IEventProcessorPrx procesador, RegistroMetricas metricas, int prefetch, int esperaMs,
            boolean soloCriticos) {
        this.soloCriticos = soloCriticos;
        this.nombre = nombre;
        this.cola = cola;
        this.persistencia = persistencia;
        this.procesador = procesador;
        this.metricas = metricas;
        this.prefetch = prefetch;
        this.esperaMs = esperaMs;
    }

    public void detener() {
        activo = false;
    }

    @Override
    public void run() {
        long espera = 200;
        while (activo) {
            try {
                Mensaje[] lote = cola.tomar(MessageQueue.COLA_CRITICOS, prefetch, soloCriticos ? esperaMs : 0);
                String origen = MessageQueue.COLA_CRITICOS;
                if (lote.length == 0 && !soloCriticos) {
                    lote = cola.tomar(MessageQueue.COLA_TELEMETRIA, prefetch, esperaMs);
                    origen = MessageQueue.COLA_TELEMETRIA;
                }
                if (lote.length > 0) {
                    procesar(origen, lote);
                }
                espera = 200;
            } catch (com.zeroc.Ice.CommunicatorDestroyedException | com.zeroc.Ice.ObjectAdapterDeactivatedException e) {
                return;
            } catch (RuntimeException e) {
                if (!activo) {
                    return;
                }
                Log.error("%s: %s; reintenta en %d ms", nombre, e, espera);
                pausa(espera);
                espera = Math.min(espera * 2, 5000);
            }
        }
    }

    private void procesar(String origen, Mensaje[] lote) {
        long[] ids = new long[lote.length];
        Datagrama[] datagramas = new Datagrama[lote.length];
        for (int i = 0; i < lote.length; i++) {
            ids[i] = lote[i].id;
            datagramas[i] = lote[i].datagrama;
        }
        Ack[] acks;
        try {
            acks = persistencia.persistir(datagramas);
        } catch (RuntimeException e) {
            fallar(origen, lote, ids, "no se pudo guardar: " + e);
            return;
        }
        List<Datagrama> nuevos = new ArrayList<>();
        List<Datagrama> reentregados = new ArrayList<>();
        for (int i = 0; i < lote.length; i++) {
            if (acks[i].resultado == ResultadoAck.Aceptado) {
                nuevos.add(datagramas[i]);
            } else if (acks[i].resultado == ResultadoAck.Duplicado && lote[i].intentos > 0) {
                reentregados.add(datagramas[i]);
            }
        }
        try {
            if (!nuevos.isEmpty() || !reentregados.isEmpty()) {
                procesador.procesarLote(nuevos.toArray(new Datagrama[0]), reentregados.toArray(new Datagrama[0]));
            }
        } catch (RuntimeException e) {
            fallar(origen, lote, ids, "no se pudo procesar: " + e);
            return;
        }
        cola.confirmar(origen, ids);
        long ahora = System.currentTimeMillis();
        for (int i = 0; i < lote.length; i++) {
            Datagrama d = datagramas[i];
            RegistroMetricas.Resultado r = acks[i].resultado == ResultadoAck.Aceptado
                    ? RegistroMetricas.Resultado.ACEPTADO : RegistroMetricas.Resultado.DUPLICADO;
            // Tiempo desde que la cola confirmo al productor hasta que la lectura quedo guardada y procesada.
            metricas.registrar(lote[i].encoladoMs, d.meterId, Convertidores.aDominio(d.eventCode).name(), r,
                    Math.max(0, ahora - lote[i].encoladoMs) * 1_000_000L);
        }
    }

    private void fallar(String origen, Mensaje[] lote, long[] ids, String motivo) {
        Log.error("%s: %s (%d mensajes de %s); se devuelven a la cola", nombre, motivo, lote.length, origen);
        try {
            cola.rechazar(origen, ids, motivo);
        } catch (RuntimeException e) {
            Log.error("%s: no se pudo rechazar; el plazo de proceso los devolvera: %s", nombre, e);
        }
        for (Mensaje m : lote) {
            metricas.registrar(m.encoladoMs, m.datagrama.meterId, "?", RegistroMetricas.Resultado.ERROR, 0);
        }
        pausa(300);
    }

    private static void pausa(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
