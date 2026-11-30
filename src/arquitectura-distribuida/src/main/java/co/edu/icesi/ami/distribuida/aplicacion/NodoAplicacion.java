package co.edu.icesi.ami.distribuida.aplicacion;

import co.edu.icesi.ami.contrato.IConfigStorePrx;
import co.edu.icesi.ami.contrato.IEventProcessorPrx;
import co.edu.icesi.ami.contrato.ILossAnalyticsPrx;
import co.edu.icesi.ami.contrato.IRecepcionDatagramasPrx;
import co.edu.icesi.ami.contrato.IStateObserverPrx;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.ArranqueIce;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.LocalException;
import com.zeroc.Ice.ObjectAdapter;
import com.zeroc.Ice.ObjectPrx;
import com.zeroc.Ice.Util;
import com.zeroc.IceStorm.NoSuchTopic;
import com.zeroc.IceStorm.TopicManagerPrx;
import com.zeroc.IceStorm.TopicPrx;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Nodo 5. Servidor de aplicacion: JVM con Ice que aloja APIGateway (SSL :10443), GestorAutenticacion,
 * ControladorWeb y NotificadorEstados (:10400, el destino de IceStorm).
 */
public final class NodoAplicacion {

    private NodoAplicacion() {
    }

    private static <T extends ObjectPrx> T esperar(String nombre, Supplier<T> intento, int segundos) {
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
        try (Communicator com = ArranqueIce.crear(cfg, "aplicacion", true, true)) {
            Runnable listo = ArranqueIce.instalarGancho(com, "aplicacion");
            try {
                ejecutarNodo(cfg, com);
            } finally {
                listo.run();
            }
        }
        return 0;
    }

    private static void ejecutarNodo(Configuracion cfg, Communicator com) throws Exception {
        int espera = cfg.entero("aplicacion.espera_dependencias_s", 60);
        IConfigStorePrx config = esperar("IConfigStore", () -> IConfigStorePrx.checkedCast(com.stringToProxy(
                cfg.texto("aplicacion.config_store", "IConfigStore:tcp -h localhost -p 10200"))), espera);
        ITimeSeriesStorePrx almacen = esperar("ITimeSeriesStore", () -> ITimeSeriesStorePrx.checkedCast(
                com.stringToProxy(cfg.texto("aplicacion.time_series_store",
                        "ITimeSeriesStore:tcp -h localhost -p 10200"))), espera);
        CatalogoTopologia catalogo = Convertidores.aCatalogo(config.obtenerTopologia());

        // Estos proxies no se comprueban al arrancar: el balance y la ingesta pueden iniciar despues.
        ILossAnalyticsPrx analitica = ILossAnalyticsPrx.uncheckedCast(com.stringToProxy(
                cfg.texto("aplicacion.analitica", "ILossAnalytics:tcp -h localhost -p 10300")));
        IEventProcessorPrx procesador = IEventProcessorPrx.uncheckedCast(com.stringToProxy(
                cfg.texto("aplicacion.procesador", "IEventProcessor:tcp -h localhost -p 10100")));
        IRecepcionDatagramasPrx ingesta = IRecepcionDatagramasPrx.uncheckedCast(com.stringToProxy(
                cfg.texto("aplicacion.ingesta", "IRecepcionDatagramas:tcp -h localhost -p 10100")));

        GestorAutenticacion auth = new GestorAutenticacion(config::buscarCuenta,
                cfg.entero("aplicacion.sesion_minutos", 120));
        NotificadorEstados notificador = new NotificadorEstados(catalogo, auth);
        notificador.sincronizar(almacen.cargarEstados());
        ControladorWeb controlador = new ControladorWeb(catalogo, auth, notificador, almacen, analitica, procesador,
                ingesta);
        ApiGateway gateway = new ApiGateway(auth, controlador, notificador, cfg.entero("aplicacion.gateway.cache_s", 60));

        // Adaptador interno: el destino de IceStorm. Se publica con el host alcanzable desde el nodo 2.
        String internos = cfg.texto("aplicacion.notificador.endpoints", "tcp -h 0.0.0.0 -p 10400");
        com.getProperties().setProperty("Notificador.PublishedEndpoints",
                cfg.texto("aplicacion.notificador.publicado", "tcp -h localhost -p 10400"));
        ObjectAdapter adaptadorInterno = com.createObjectAdapterWithEndpoints("Notificador", internos);
        ObjectPrx observadorPrx = adaptadorInterno.add(notificador.comoObservador(), Util.stringToIdentity("IStateObserver"));
        adaptadorInterno.activate();

        // Adaptador publico: el gateway, por SSL.
        String endpoints = ArranqueIce.endpoint(cfg, cfg.texto("aplicacion.gateway.endpoints",
                "ssl -h 0.0.0.0 -p 10443"));
        ObjectAdapter adaptadorGateway = com.createObjectAdapterWithEndpoints("Gateway", endpoints);
        adaptadorGateway.add(gateway, Util.stringToIdentity("IAPIGateway"));
        adaptadorGateway.add(gateway.stream(), Util.stringToIdentity("IStateStream"));
        adaptadorGateway.activate();

        ScheduledExecutorService reloj = Executors.newScheduledThreadPool(1, r -> {
            Thread t = new Thread(r, "nodo-aplicacion");
            t.setDaemon(true);
            return t;
        });
        String gestor = cfg.texto("aplicacion.icestorm.gestor_topicos", "AMI/TopicManager:tcp -h localhost -p 10101");
        String topico = cfg.texto("aplicacion.icestorm.topico", "estados-red");
        boolean[] suscrito = {false};
        // La suscripcion se renueva cada 30 s: si IceStorm arranco despues o la perdio, se recupera sola.
        reloj.scheduleWithFixedDelay(() -> suscribirIceStorm(com, gestor, topico, observadorPrx, suscrito), 0, 30,
                TimeUnit.SECONDS);
        int refresco = cfg.entero("aplicacion.refresco_estado_s", 30);
        reloj.scheduleWithFixedDelay(() -> {
            try {
                notificador.refrescar(almacen);
            } catch (LocalException e) {
                Log.error("No se pudo resincronizar el estado: %s", e.ice_id());
            }
        }, refresco, refresco, TimeUnit.SECONDS);

        Log.info("Nodo 5 listo: IAPIGateway e IStateStream en %s | NotificadorEstados en %s | %d transformadores",
                endpoints, internos, catalogo.transformadores().size());
        try {
            com.waitForShutdown();
        } finally {
            reloj.shutdownNow();
            notificador.cerrar();
            Log.info("Cache del gateway: %d aciertos, %d fallos | avisos recibidos %d, enviados %d",
                    gateway.aciertosCache(), gateway.fallosCache(), notificador.recibidos(), notificador.enviados());
        }
    }

    private static void suscribirIceStorm(Communicator com, String gestor, String topico, ObjectPrx observador,
            boolean[] suscrito) {
        try {
            TopicManagerPrx tm = TopicManagerPrx.checkedCast(com.stringToProxy(gestor));
            if (tm == null) {
                throw new IllegalStateException("no es un TopicManager: " + gestor);
            }
            TopicPrx topic;
            try {
                topic = tm.retrieve(topico);
            } catch (NoSuchTopic e) {
                try {
                    topic = tm.create(topico);
                } catch (com.zeroc.IceStorm.TopicExists ya) {
                    topic = tm.retrieve(topico);
                }
            }
            // Oneway: IceStorm no espera la respuesta del suscriptor. Volver a suscribir con la misma
            // identidad reemplaza la suscripcion anterior.
            topic.subscribeAndGetPublisher(Map.of(), observador.ice_oneway());
            if (!suscrito[0]) {
                Log.info("NotificadorEstados suscrito al topico %s de IceStorm (%s)", topico, gestor);
                suscrito[0] = true;
            }
        } catch (com.zeroc.IceStorm.AlreadySubscribed ya) {
            // La suscripcion sigue vigente: es el caso normal en cada renovacion.
            suscrito[0] = true;
        } catch (LocalException | NoSuchTopic | IllegalStateException
                | com.zeroc.IceStorm.BadQoS
                | com.zeroc.IceStorm.InvalidSubscriber e) {
            suscrito[0] = false;
            Log.error("IceStorm no disponible para suscribir (%s): %s", gestor, e.getClass().getSimpleName());
        }
    }
}
