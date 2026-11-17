package co.edu.icesi.ami.simulador.eventos;

import co.edu.icesi.ami.simulador.config.ConfiguracionSimulador.Evento;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.PriorityBlockingQueue;

/**
 * Decide el evento de cada datagrama: por probabilidad o forzado.
 * Los eventos forzados se reparten al azar a lo largo de la corrida y los toma el primer hilo que pase despues de
 * su instante programado.
 */
public final class SelectorEventos {

    private record Programado(long instanteMs, Evento evento) implements Comparable<Programado> {
        @Override
        public int compareTo(Programado o) {
            return Long.compare(instanteMs, o.instanteMs);
        }
    }

    private final List<Map.Entry<Evento, Double>> acumuladas = new ArrayList<>();
    private final PriorityBlockingQueue<Programado> forzados = new PriorityBlockingQueue<>();

    public SelectorEventos(Map<Evento, Double> probabilidades, Map<Evento, Integer> forzar, long inicioMs,
            long duracionMs, Random azar) {
        double suma = 0;
        Map<Evento, Double> ordenadas = new EnumMap<>(Evento.class);
        ordenadas.putAll(probabilidades);
        for (Map.Entry<Evento, Double> e : ordenadas.entrySet()) {
            if (e.getKey() == Evento.NORMAL || e.getValue() <= 0) {
                continue;
            }
            suma += e.getValue();
            acumuladas.add(Map.entry(e.getKey(), suma));
        }
        if (suma > 1) {
            throw new IllegalArgumentException("Las probabilidades de eventos suman mas de 1: " + suma);
        }
        List<Programado> lista = new ArrayList<>();
        forzar.forEach((ev, n) -> {
            for (int i = 0; i < n; i++) {
                lista.add(new Programado(inicioMs + (long) (azar.nextDouble() * duracionMs * 0.9), ev));
            }
        });
        Collections.shuffle(lista, azar);
        forzados.addAll(lista);
    }

    /** Evento forzado cuyo instante ya paso, o null. */
    public Evento tomarForzado(long ahoraMs) {
        Programado p = forzados.peek();
        if (p != null && p.instanteMs() <= ahoraMs) {
            Programado tomado = forzados.poll();
            return tomado == null ? null : tomado.evento();
        }
        return null;
    }

    /** Devuelve un forzado que el dispositivo no admite, para que lo tome otro. */
    public void devolver(Evento e, long instanteMs) {
        forzados.add(new Programado(instanteMs, e));
    }

    public Evento aleatorio(Random azar) {
        double x = azar.nextDouble();
        for (Map.Entry<Evento, Double> e : acumuladas) {
            if (x < e.getValue()) {
                return e.getKey();
            }
        }
        return Evento.NORMAL;
    }

    public int forzadosPendientes() {
        return forzados.size();
    }
}
