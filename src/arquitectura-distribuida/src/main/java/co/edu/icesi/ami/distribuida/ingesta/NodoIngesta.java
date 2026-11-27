package co.edu.icesi.ami.distribuida.ingesta;

import co.edu.icesi.ami.contrato.IConfigStorePrx;
import co.edu.icesi.ami.contrato.IEventProcessorPrx;
import co.edu.icesi.ami.contrato.IMessageConsumerPrx;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.dominio.EstadoTransformador;
import co.edu.icesi.ami.distribuida.mensajeria.MessageQueue;
import co.edu.icesi.ami.distribuida.metricas.RegistroMetricas;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.ArranqueIce;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.LocalException;
import com.zeroc.Ice.ObjectAdapter;
import com.zeroc.Ice.ObjectPrx;
import com.zeroc.Ice.Util;
import java.util.ArrayList;
import java.util.List;

/**
 * Nodo 2. Ingesta y mensajeria: JVM con Ice (puerto 10100) que aloja MessageQueue, PersistirDatagramas,
 * IngestWorker {1..N} y ProcesadorEventos; el canal de eventos es IceStorm (IceBox, ver scripts/icestorm).
 *
 * Comandos: {@code ingesta} levanta todo; {@code trabajador} levanta solo IngestWorker contra una cola remota
 * (para repartir el consumo en otra JVM u otro equipo).
 */
public final class NodoIngesta {

    private NodoIngesta() {
    }

    /** Espera a que el nodo de almacenamiento responda (arranque en cualquier orden). */
    static <T extends ObjectPrx> T esperarProxy(String nombre, java.util.function.Supplier<T> intento, int segundos) {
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

    public static int ejecutar(Configuracion cfg) throws Exception {
        try (Communicator com = ArranqueIce.crear(cfg, "ingesta")) {
            Runnable listo = ArranqueIce.instalarGancho(com, "ingesta");
            try {
                ejecutarNodo(cfg, com);
            } finally {
                listo.run();
            }
        }
        return 0;
    }

    private static void ejecutarNodo(Configuracion cfg, Communicator com) throws Exception {
        {
            int espera = cfg.entero("ingesta.espera_dependencias_s", 60);
            IConfigStorePrx config = esperarProxy("IConfigStore", () -> IConfigStorePrx.checkedCast(
                    com.stringToProxy(cfg.texto("ingesta.config_store", "IConfigStore:tcp -h localhost -p 10200"))),
                    espera);
            ITimeSeriesStorePrx almacen = esperarProxy("ITimeSeriesStore", () -> ITimeSeriesStorePrx.checkedCast(
                    com.stringToProxy(cfg.texto("ingesta.time_series_store",
                            "ITimeSeriesStore:tcp -h localhost -p 10200"))), espera);
            CatalogoTopologia catalogo = Convertidores.aCatalogo(config.obtenerTopologia());
            List<EstadoTransformador> guardados = new ArrayList<>();
            for (var e : almacen.cargarEstados()) {
                guardados.add(Convertidores.aDominio(e));
            }
            Log.info("Topologia: %d circuitos, %d transformadores, %d medidores | estados guardados: %d",
                    catalogo.circuitos().size(), catalogo.transformadores().size(), catalogo.cantidadMedidores(),
                    guardados.size());

            var dirMetricas = cfg.ruta("metricas.directorio", "resultados");
            int intervalo = cfg.entero("metricas.intervalo_reporte_s", 5);
            boolean crudo = cfg.booleano("metricas.registrar_cada_datagrama", true);
            try (RegistroMetricas metricasIngesta = new RegistroMetricas(dirMetricas, "distribuida-ingesta", intervalo,
                    crudo);
                    RegistroMetricas metricasPersistencia = new RegistroMetricas(dirMetricas,
                            "distribuida-persistencia", intervalo, crudo);
                    MessageQueue cola = new MessageQueue(cfg, new ValidadorDatagrama(catalogo,
                            cfg.decimal("ingesta.validacion.voltaje_max", 50000.0),
                            cfg.decimal("ingesta.validacion.potencia_max_kw", 100000.0)), metricasIngesta)) {

                PublicadorEstados publicador = new PublicadorEstados(com,
                        cfg.texto("ingesta.icestorm.gestor_topicos", "AMI/TopicManager:tcp -h localhost -p 10101"),
                        cfg.texto("ingesta.icestorm.topico", "estados-red"),
                        cfg.largo("ingesta.icestorm.reintento_ms", 5000));
                ProcesadorEventos procesador = new ProcesadorEventos(catalogo, almacen, publicador, guardados);

                String endpoints = cfg.texto("ingesta.endpoints", "tcp -h 0.0.0.0 -p 10100");
                ObjectAdapter adaptador = com.createObjectAdapterWithEndpoints("RecepcionAMI", endpoints);
                adaptador.add(cola.productor(), Util.stringToIdentity(
                        cfg.texto("ingesta.identidad", "IRecepcionDatagramas")));
                adaptador.add(cola.consumidor(), Util.stringToIdentity("IMessageConsumer"));
                adaptador.add(procesador, Util.stringToIdentity("IEventProcessor"));
                adaptador.activate();

                int trabajadores = cfg.entero("ingesta.trabajadores", 4);
                IMessageConsumerPrx consumidor = IMessageConsumerPrx.uncheckedCast(
                        adaptador.createProxy(Util.stringToIdentity("IMessageConsumer")));
                IEventProcessorPrx proc = IEventProcessorPrx.uncheckedCast(
                        adaptador.createProxy(Util.stringToIdentity("IEventProcessor")));
                List<IngestWorker> workers = lanzarTrabajadores(cfg, trabajadores, consumidor,
                        new PersistirDatagramas(almacen), proc, metricasPersistencia);
                Log.info("Nodo 2 listo: IRecepcionDatagramas, IMessageConsumer e IEventProcessor en %s | "
                        + "%d IngestWorker | IceStorm %s", endpoints, trabajadores,
                        cfg.texto("ingesta.icestorm.gestor_topicos", "AMI/TopicManager:tcp -h localhost -p 10101"));

                try {
                    com.waitForShutdown();
                } finally {
                    workers.forEach(IngestWorker::detener);
                    Log.info("Cola al cerrar: %d pendientes, %d mensajes muertos; avisos descartados %d",
                            cola.pendientes(), cola.muertos(), publicador.descartados());
                }
            }
        }
    }

    /** Comando {@code trabajador}: IngestWorker en otra JVM, contra la cola y el procesador del nodo 2. */
    public static int ejecutarTrabajador(Configuracion cfg) throws Exception {
        try (Communicator com = ArranqueIce.crear(cfg, "ingesta")) {
            Runnable listo = ArranqueIce.instalarGancho(com, "trabajador");
            try {
                ejecutarTrabajadores(cfg, com);
            } finally {
                listo.run();
            }
        }
        return 0;
    }

    private static void ejecutarTrabajadores(Configuracion cfg, Communicator com) throws Exception {
        {
            int espera = cfg.entero("ingesta.espera_dependencias_s", 60);
            String host = cfg.texto("ingesta.trabajador.nodo_ingesta", "tcp -h localhost -p 10100");
            IMessageConsumerPrx consumidor = esperarProxy("IMessageConsumer", () -> IMessageConsumerPrx.checkedCast(
                    com.stringToProxy("IMessageConsumer:" + host)), espera);
            IEventProcessorPrx proc = IEventProcessorPrx.checkedCast(com.stringToProxy("IEventProcessor:" + host));
            ITimeSeriesStorePrx almacen = esperarProxy("ITimeSeriesStore", () -> ITimeSeriesStorePrx.checkedCast(
                    com.stringToProxy(cfg.texto("ingesta.time_series_store",
                            "ITimeSeriesStore:tcp -h localhost -p 10200"))), espera);
            try (RegistroMetricas metricas = new RegistroMetricas(cfg.ruta("metricas.directorio", "resultados"),
                    "distribuida-trabajador", cfg.entero("metricas.intervalo_reporte_s", 5),
                    cfg.booleano("metricas.registrar_cada_datagrama", true))) {
                int n = cfg.entero("ingesta.trabajadores", 4);
                List<IngestWorker> workers = lanzarTrabajadores(cfg, n, consumidor, new PersistirDatagramas(almacen),
                        proc, metricas);
                Log.info("%d IngestWorker remotos contra %s", n, host);
                try {
                    com.waitForShutdown();
                } finally {
                    workers.forEach(IngestWorker::detener);
                }
            }
        }
    }

    private static List<IngestWorker> lanzarTrabajadores(Configuracion cfg, int n, IMessageConsumerPrx consumidor,
            IPersistReceptor persistencia, IEventProcessorPrx procesador, RegistroMetricas metricas) {
        List<IngestWorker> workers = new ArrayList<>();
        int prefetch = cfg.entero("ingesta.prefetch", 2000);
        int esperaMs = cfg.entero("ingesta.espera_cola_ms", 200);
        // n consumidores competitivos y, si hay alguno, uno mas dedicado a los eventos criticos.
        for (int i = n > 0 ? 0 : 1; i <= n; i++) {
            String nombre = i == 0 ? "IngestWorker-criticos" : "IngestWorker-" + i;
            IngestWorker w = new IngestWorker(nombre, consumidor, persistencia, procesador, metricas, prefetch,
                    esperaMs, i == 0);
            Thread t = new Thread(w, nombre);
            t.setDaemon(true);
            t.start();
            workers.add(w);
        }
        return workers;
    }
}
