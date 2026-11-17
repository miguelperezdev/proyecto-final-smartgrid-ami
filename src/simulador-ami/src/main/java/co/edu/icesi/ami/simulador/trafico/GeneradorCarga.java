package co.edu.icesi.ami.simulador.trafico;

import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.IRecepcionDatagramasPrx;
import co.edu.icesi.ami.contrato.ResultadoAck;
import co.edu.icesi.ami.simulador.config.ConfiguracionSimulador.Evento;
import co.edu.icesi.ami.simulador.dispositivos.DispositivoSimulado;
import co.edu.icesi.ami.simulador.eventos.SelectorEventos;
import co.edu.icesi.ami.simulador.metricas.MetricasSimulador;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * Productor concurrente (Producer + Thread pool): N hilos, cada uno con su grupo de dispositivos,
 * envian a la tasa objetivo. Si el destino no da abasto, los hilos envian lo mas rapido que pueden y la tasa
 * real queda por debajo de la objetivo: eso es lo que se mide.
 *
 * Reliable Messaging del lado del emisor: los eventos criticos se reintentan con espera exponencial hasta recibir
 * ACK; los normales se envian una sola vez y, si no hay ACK, cuentan como perdidos.
 */
public final class GeneradorCarga {

    public record Parametros(int hilos, int lote, double tasaTotalDps, long duracionMs, int reintentosCriticos,
            int esperaInicialMs, int esperaMaximaMs, long semilla) {
    }

    private final IRecepcionDatagramasPrx destino;
    private final List<DispositivoSimulado> dispositivos;
    private final SelectorEventos selector;
    private final MetricasSimulador metricas;
    private final Parametros p;

    public GeneradorCarga(IRecepcionDatagramasPrx destino, List<DispositivoSimulado> dispositivos,
            SelectorEventos selector, MetricasSimulador metricas, Parametros p) {
        this.destino = destino;
        this.dispositivos = dispositivos;
        this.selector = selector;
        this.metricas = metricas;
        this.p = p;
    }

    public void ejecutar(long inicioMs) throws InterruptedException {
        int hilos = Math.min(p.hilos(), dispositivos.size());
        List<List<DispositivoSimulado>> grupos = new ArrayList<>();
        for (int i = 0; i < hilos; i++) {
            grupos.add(new ArrayList<>());
        }
        for (int i = 0; i < dispositivos.size(); i++) {
            grupos.get(i % hilos).add(dispositivos.get(i));
        }
        ExecutorService pool = Executors.newFixedThreadPool(hilos, r -> new Thread(r, "productor"));
        long finMs = inicioMs + p.duracionMs();
        for (int i = 0; i < hilos; i++) {
            List<DispositivoSimulado> grupo = grupos.get(i);
            Random azar = new Random(p.semilla() + i);
            pool.submit(() -> producir(grupo, azar, p.tasaTotalDps() / hilos, finMs));
        }
        pool.shutdown();
        pool.awaitTermination(p.duracionMs() + 600_000, TimeUnit.MILLISECONDS);
    }

    private void producir(List<DispositivoSimulado> grupo, Random azar, double tasaHilo, long finMs) {
        long nanosPorLote = (long) (p.lote() * 1_000_000_000.0 / tasaHilo);
        long siguiente = System.nanoTime();
        int cursor = 0;
        try {
            while (System.currentTimeMillis() < finMs && !Thread.currentThread().isInterrupted()) {
                Datagrama[] lote = new Datagrama[p.lote()];
                for (int i = 0; i < lote.length; i++) {
                    DispositivoSimulado d = grupo.get(cursor++ % grupo.size());
                    lote[i] = d.siguiente(elegirEvento(d, azar), System.currentTimeMillis(), azar);
                }
                enviar(lote);
                siguiente += nanosPorLote;
                long espera = siguiente - System.nanoTime();
                if (espera > 0) {
                    LockSupport.parkNanos(espera);
                } else if (espera < -1_000_000_000L) {
                    // Atrasado mas de 1 s: no acumular deuda, seguir al ritmo que permita el destino.
                    siguiente = System.nanoTime();
                }
            }
        } catch (RuntimeException e) {
            System.err.println("Hilo productor detenido: " + e);
        }
    }

    private Evento elegirEvento(DispositivoSimulado d, Random azar) {
        long ahora = System.currentTimeMillis();
        Evento forzado = selector.tomarForzado(ahora);
        if (forzado != null) {
            if (d.admite(forzado)) {
                return forzado;
            }
            selector.devolver(forzado, ahora);
        }
        Evento e = selector.aleatorio(azar);
        return d.admite(e) ? e : Evento.NORMAL;
    }

    private void enviar(Datagrama[] lote) {
        for (Datagrama d : lote) {
            metricas.enviados.increment();
            if (esCritico(d)) {
                metricas.criticosEnviados.increment();
            }
        }
        long inicioMs = System.currentTimeMillis();
        long t0 = System.nanoTime();
        Ack[] acks;
        try {
            acks = lote.length == 1 ? new Ack[] {destino.enviar(lote[0])} : destino.enviarLote(lote);
        } catch (com.zeroc.Ice.LocalException e) {
            metricas.llamada(inicioMs, lote.length, (System.nanoTime() - t0) / 1000, nombre(e));
            metricas.llamadasFallidas.increment();
            for (Datagrama d : lote) {
                if (esCritico(d)) {
                    reintentar(d);
                } else {
                    metricas.perdidos.increment();
                }
            }
            return;
        }
        metricas.llamada(inicioMs, lote.length, (System.nanoTime() - t0) / 1000, "ok");
        for (int i = 0; i < lote.length; i++) {
            contar(lote[i], acks[i]);
        }
    }

    private void reintentar(Datagrama d) {
        long espera = p.esperaInicialMs();
        for (int intento = 1; intento <= p.reintentosCriticos(); intento++) {
            LockSupport.parkNanos(espera * 1_000_000L);
            metricas.reintentos.increment();
            long inicioMs = System.currentTimeMillis();
            long t0 = System.nanoTime();
            try {
                Ack ack = destino.enviar(d);
                metricas.llamada(inicioMs, 1, (System.nanoTime() - t0) / 1000, "ok");
                contar(d, ack);
                return;
            } catch (com.zeroc.Ice.LocalException e) {
                metricas.llamada(inicioMs, 1, (System.nanoTime() - t0) / 1000, nombre(e));
                espera = Math.min(espera * 2, p.esperaMaximaMs());
            }
        }
        metricas.perdidos.increment();
    }

    private void contar(Datagrama d, Ack ack) {
        if (ack.resultado == ResultadoAck.Aceptado) {
            metricas.aceptados.increment();
        } else if (ack.resultado == ResultadoAck.Duplicado) {
            metricas.duplicados.increment();
        } else {
            metricas.rechazados.increment();
            return;
        }
        if (esCritico(d)) {
            metricas.criticosConfirmados.increment();
        }
    }

    private static boolean esCritico(Datagrama d) {
        return d.eventCode == co.edu.icesi.ami.contrato.CodigoEvento.LastGasp
                || d.eventCode == co.edu.icesi.ami.contrato.CodigoEvento.Tamper;
    }

    private static String nombre(Exception e) {
        return e.getClass().getSimpleName();
    }
}
