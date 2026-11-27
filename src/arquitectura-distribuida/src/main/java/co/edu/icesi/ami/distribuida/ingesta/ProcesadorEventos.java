package co.edu.icesi.ami.distribuida.ingesta;

import co.edu.icesi.ami.contrato.AlarmaDto;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.IEventProcessor;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.dominio.EstadoAlarma;
import co.edu.icesi.ami.distribuida.dominio.EstadoTransformador;
import co.edu.icesi.ami.distribuida.dominio.Lectura;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Componente ProcesadorEventos del nodo 2: es el modelo del MVC (calcula el estado de la red) y el publicador del
 * Observer (avisa cada cambio por IceStorm).
 *
 * Por cada lote de lecturas nuevas: abre las alarmas de los criticos, calcula el estado de cada transformador,
 * lo guarda en RepositorioAMI y solo despues lo publica (memoria e IceStorm nunca van adelante de la base).
 * Los transformadores de un lote se bloquean en orden alfabetico para que varios IngestWorker no se crucen.
 */
public final class ProcesadorEventos implements IEventProcessor {

    private final CatalogoTopologia catalogo;
    private final ITimeSeriesStorePrx almacen;
    private final PublicadorEstados publicador;
    private final Map<String, EstadoTransformador> estados = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> candados = new ConcurrentHashMap<>();

    public ProcesadorEventos(CatalogoTopologia catalogo, ITimeSeriesStorePrx almacen, PublicadorEstados publicador,
            List<EstadoTransformador> guardados) {
        this.catalogo = catalogo;
        this.almacen = almacen;
        this.publicador = publicador;
        catalogo.transformadores().forEach(t -> {
            estados.put(t.transformerId(), EstadoTransformador.inicial(t.transformerId(), t.circuitId()));
            candados.put(t.transformerId(), new ReentrantLock());
        });
        guardados.stream().filter(e -> estados.containsKey(e.transformerId()))
                .forEach(e -> estados.put(e.transformerId(), e));
    }

    private String zona(String circuitId) {
        return catalogo.circuito(circuitId).map(c -> c.zona()).orElse("");
    }

    @Override
    public void procesarLote(Datagrama[] nuevos, Datagrama[] reentregados, Current current) {
        // Reentregados: la lectura ya estaba guardada. Solo se asegura la alarma de los criticos (idempotente),
        // porque el procesamiento pudo haber fallado despues de guardar la lectura.
        for (Datagrama d : reentregados) {
            if (Convertidores.esCritico(d)) {
                almacen.abrirAlarma(d, circuito(d.transformerId));
            }
        }
        if (nuevos.length == 0) {
            return;
        }
        Map<String, List<Datagrama>> porTransformador = new TreeMap<>();
        for (Datagrama d : nuevos) {
            porTransformador.computeIfAbsent(d.transformerId, k -> new ArrayList<>()).add(d);
        }
        List<ReentrantLock> tomados = new ArrayList<>();
        try {
            for (String t : porTransformador.keySet()) {
                ReentrantLock l = candado(t);
                l.lock();
                tomados.add(l);
            }
            List<EstadoTransformador> cambiados = new ArrayList<>();
            List<AlarmaDto> alarmasNuevas = new ArrayList<>();
            for (Map.Entry<String, List<Datagrama>> e : porTransformador.entrySet()) {
                EstadoTransformador estado = estados.get(e.getKey());
                String circuito = estado.circuitId();
                for (Datagrama d : e.getValue()) {
                    Lectura l = Convertidores.aLectura(d);
                    int alarmaNueva = 0;
                    if (l.evento().esCritico() && almacen.abrirAlarma(d, circuito)) {
                        alarmaNueva = 1;
                        alarmasNuevas.add(new AlarmaDto(0, d.meterId, d.transformerId, circuito, d.timestampMs,
                                d.eventCode, co.edu.icesi.ami.contrato.EstadoAlarma.Abierta,
                                System.currentTimeMillis(), 0));
                    }
                    estado = estado.conLectura(l, alarmaNueva);
                }
                cambiados.add(estado);
            }
            almacen.guardarEstados(cambiados.stream().map(x -> Convertidores.aDto(x, zona(x.circuitId())))
                    .toArray(co.edu.icesi.ami.contrato.EstadoTransformador[]::new));
            cambiados.forEach(x -> estados.put(x.transformerId(), x));
            publicador.publicarEstados(cambiados.stream().map(x -> Convertidores.aDto(x, zona(x.circuitId()))).toList());
            alarmasNuevas.forEach(publicador::publicarAlarma);
        } finally {
            for (int i = tomados.size() - 1; i >= 0; i--) {
                tomados.get(i).unlock();
            }
        }
    }

    @Override
    public String cambiarEstadoAlarma(long idAlarma, co.edu.icesi.ami.contrato.EstadoAlarma nuevoSlice,
            Current current) {
        AlarmaDto a = almacen.buscarAlarma(idAlarma);
        if (a.id == 0) {
            return "No existe la alarma " + idAlarma;
        }
        EstadoAlarma actual = Convertidores.aDominio(a.estado);
        EstadoAlarma nuevo = Convertidores.aDominio(nuevoSlice);
        if (!actual.puedePasarA(nuevo)) {
            return "No se puede pasar de " + actual + " a " + nuevo;
        }
        ReentrantLock l = candado(a.transformerId);
        l.lock();
        try {
            if (!almacen.cambiarEstadoAlarma(idAlarma, a.estado, nuevoSlice)) {
                return "La alarma cambio de estado mientras tanto; consulte de nuevo";
            }
            int delta = actual.pendiente() && !nuevo.pendiente() ? -1 : 0;
            EstadoTransformador e = estados.get(a.transformerId);
            if (delta != 0) {
                e = e.conCambioAlarmas(delta);
                almacen.guardarEstados(new co.edu.icesi.ami.contrato.EstadoTransformador[] {
                    Convertidores.aDto(e, zona(e.circuitId()))});
                estados.put(a.transformerId, e);
                publicador.publicarEstados(List.of(Convertidores.aDto(e, zona(e.circuitId()))));
            }
            a.estado = nuevoSlice;
            if (!nuevo.pendiente()) {
                a.cerradaEnMs = System.currentTimeMillis();
            }
            publicador.publicarAlarma(a);
            Log.info("Alarma %d: %s -> %s", idAlarma, actual, nuevo);
            return "";
        } finally {
            l.unlock();
        }
    }

    @Override
    public co.edu.icesi.ami.contrato.EstadoTransformador[] estados(Current current) {
        return estados.values().stream().map(e -> Convertidores.aDto(e, zona(e.circuitId())))
                .toArray(co.edu.icesi.ami.contrato.EstadoTransformador[]::new);
    }

    private String circuito(String transformerId) {
        String c = catalogo.circuitoDe(transformerId);
        return c == null ? "" : c;
    }

    private ReentrantLock candado(String transformerId) {
        ReentrantLock l = candados.get(transformerId);
        if (l == null) {
            throw new IllegalArgumentException("Transformador desconocido: " + transformerId);
        }
        return l;
    }
}
