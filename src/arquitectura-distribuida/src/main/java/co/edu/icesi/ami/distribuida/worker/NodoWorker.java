package co.edu.icesi.ami.distribuida.worker;

import co.edu.icesi.ami.contrato.IDataReaderPrx;
import co.edu.icesi.ami.distribuida.config.Argumentos;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.util.ArranqueIce;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.LocalException;
import com.zeroc.Ice.ObjectAdapter;
import com.zeroc.Ice.Util;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * Nodo 6. Worker analitico {1..N} (Master/Worker): WorkerPerdidas (ITaskAssign) y LectorDataSet (IPartitionLoader).
 * Lee el historico solo por IDataReader del nodo 3 y entrega los resultados al IResultCollector del Master (nodo 4).
 * Se pueden levantar varios en una PC (cada uno con su puerto) o uno por PC.
 *
 * Comandos: {@code worker} (servicio) y {@code columnar} (construye la copia columnar local del historico).
 */
public final class NodoWorker {

    private NodoWorker() {
    }

    private static <T> T esperar(String nombre, Supplier<T> intento, int segundos) {
        long limite = System.currentTimeMillis() + segundos * 1000L;
        while (true) {
            try {
                return intento.get();
            } catch (LocalException e) {
                if (System.currentTimeMillis() > limite) {
                    throw new IllegalStateException("No responde " + nombre + " tras " + segundos + " s: " + e, e);
                }
                Log.info("Esperando a %s...", nombre);
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ie);
                }
            }
        }
    }

    private static LectorDataSet lector(Configuracion cfg, Communicator com) {
        IDataReaderPrx remoto = esperar("IDataReader", () -> IDataReaderPrx.checkedCast(com.stringToProxy(
                cfg.texto("worker.data_reader", "IDataReader:tcp -h localhost -p 10200"))),
                cfg.entero("worker.espera_dependencias_s", 60));
        return new LectorDataSet(remoto, cfg.entero("worker.lote_filas", 50000));
    }

    // ------------------------------------------------------------------ servicio

    public static int servir(Configuracion cfg, Argumentos a) throws Exception {
        String puerto = a.opcion("puerto", null);
        String endpoints = puerto != null ? "tcp -h 0.0.0.0 -p " + puerto
                : cfg.texto("worker.endpoints", "tcp -h 0.0.0.0 -p 10310");
        String nombre = a.opcion("nombre", cfg.texto("worker.nombre", "worker-" + endpoints.replaceAll(".*-p ", "")));
        int hilos = cfg.entero("worker.hilos", 4);
        try (Communicator com = ArranqueIce.crear(cfg, "worker")) {
            Runnable listo = ArranqueIce.instalarGancho(com, "worker");
            try {
                LectorDataSet lector = lector(cfg, com);
                try (SelectorFuente fuentes = selector(cfg, lector, true)) {
                    fuentes.para(cfg.entero("worker.anio_precarga", 2025));
                    WorkerPerdidas worker = new WorkerPerdidas(nombre, fuentes::para, hilos);
                    ObjectAdapter adaptador = com.createObjectAdapterWithEndpoints("Worker", endpoints);
                    adaptador.add(worker, Util.stringToIdentity("ITaskAssign"));
                    adaptador.activate();
                    Log.info("Nodo 6 listo: %s con ITaskAssign en %s | %d hilos | fuente %s", nombre, endpoints, hilos,
                            cfg.texto("worker.fuente", "columnar"));
                    com.waitForShutdown();
                    worker.cerrar();
                }
            } finally {
                listo.run();
            }
        }
        return 0;
    }

    /** precargar solo tiene sentido en el servicio: en una construccion o una corrida unica no hace falta. */
    private static SelectorFuente selector(Configuracion cfg, LectorDataSet lector, boolean precargar) {
        String fuente = cfg.texto("worker.fuente", "columnar");
        if (!fuente.equals("columnar") && !fuente.equals("remota")) {
            throw new IllegalArgumentException("worker.fuente debe ser columnar o remota: " + fuente);
        }
        return new SelectorFuente(lector, lector::versionHistorico,
                cfg.ruta("worker.columnar.directorio", "datos/columnar"), fuente.equals("columnar"),
                precargar && cfg.booleano("worker.columnar.precargar", true));
    }

    // ------------------------------------------------------------------ almacen columnar

    /** Construye en el disco de este Worker la copia columnar del historico que sirve el nodo 3 por IDataReader. */
    public static int columnar(Configuracion cfg, Argumentos a) throws Exception {
        int anio = Integer.parseInt(a.opcion("anio", "2025"));
        Path raiz = cfg.ruta("worker.columnar.directorio", "datos/columnar");
        try (Communicator com = ArranqueIce.crear(cfg, "worker")) {
            LectorDataSet lector = lector(cfg, com);
            long version = lector.versionHistorico();
            long t0 = System.nanoTime();
            long filas = AlmacenColumnar.construir(lector, raiz, anio, version,
                    cfg.entero("worker.columnar.hilos_construccion", 4));
            Log.info("Almacen columnar %d listo en %s: %,d filas en %,d s", anio, raiz.toAbsolutePath(), filas,
                    (System.nanoTime() - t0) / 1_000_000_000L);
            if (filas == 0) {
                Log.error("El historico de %d esta vacio: importe la muestra antes de construir el almacen", anio);
                return 1;
            }
        }
        return 0;
    }
}
