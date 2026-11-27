package co.edu.icesi.ami.distribuida.aplicacion;

import co.edu.icesi.ami.contrato.AccesoDenegado;
import co.edu.icesi.ami.contrato.AlarmaDto;
import co.edu.icesi.ami.contrato.EstadoOperativo;
import co.edu.icesi.ami.contrato.EstadoTransformador;
import co.edu.icesi.ami.contrato.IStateFeed;
import co.edu.icesi.ami.contrato.IStateObserver;
import co.edu.icesi.ami.contrato.IStateObserverPrx;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;
import co.edu.icesi.ami.contrato.Sesion;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.dominio.Transformador;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import com.zeroc.Ice.LocalException;
import com.zeroc.Ice.ObjectPrx;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.LongAdder;

/**
 * Componente NotificadorEstados del nodo 5 (patron Observer).
 *
 * <ul>
 * <li>Como <b>observador</b> se suscribe al topico de IceStorm: recibe cada cambio de estado y de alarma
 *     ({@link IStateObserver}) que publica ProcesadorEventos del nodo 2.</li>
 * <li>Como <b>publicador</b> mantiene el registro de suscripciones por zona ({@link IStateFeed}) y reenvia a cada
 *     dashboard solo lo de las zonas que vigila. Los 30 operadores no consultan: reciben el aviso.</li>
 * </ul>
 * Guarda una copia del ultimo estado de cada transformador, que usa ControladorWeb para las consultas.
 * Como los avisos de IceStorm no tienen garantia de entrega, la copia se resincroniza con el almacen cada
 * {@code refresco_estado_s} y los cambios que descubre se reenvian a los dashboards.
 */
public final class NotificadorEstados {

    private record Suscriptor(String token, Set<String> zonas, IStateObserverPrx destino, String identidad) {
    }

    private final CatalogoTopologia catalogo;
    private final GestorAutenticacion auth;
    private final Map<String, EstadoTransformador> estados = new ConcurrentHashMap<>();
    private final List<Suscriptor> suscriptores = new CopyOnWriteArrayList<>();
    private final ExecutorService envio = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "notificador-envio");
        t.setDaemon(true);
        return t;
    });
    private final LongAdder recibidos = new LongAdder();
    private final LongAdder enviados = new LongAdder();

    public NotificadorEstados(CatalogoTopologia catalogo, GestorAutenticacion auth) {
        this.catalogo = catalogo;
        this.auth = auth;
        for (Transformador t : catalogo.transformadores()) {
            estados.put(t.transformerId(), new EstadoTransformador(t.transformerId(), t.circuitId(),
                    zonaDe(t.circuitId()), 0, 0, 0, co.edu.icesi.ami.contrato.CodigoEvento.Normal, 0, 0,
                    EstadoOperativo.SinDatos));
        }
    }

    private String zonaDe(String circuitId) {
        return catalogo.circuito(circuitId).map(c -> c.zona()).orElse("");
    }

    // ------------------------------------------------------------------ estado cacheado

    /** Incorpora los estados guardados (arranque y resincronizacion periodica). Avisa lo que haya cambiado. */
    public void sincronizar(EstadoTransformador[] guardados) {
        for (EstadoTransformador e : guardados) {
            EstadoTransformador previo = estados.get(e.transformerId);
            if (previo != null && !previo.equals(e)) {
                estados.put(e.transformerId, e);
                if (previo.ultimoTsMs != 0 || e.ultimoTsMs != 0) {
                    reenviarEstado(e);
                }
            }
        }
    }

    public List<EstadoTransformador> estadosDeZona(String zona) {
        List<EstadoTransformador> lista = new ArrayList<>();
        for (EstadoTransformador e : new TreeMap<>(estados).values()) {
            if (e.zona.equals(zona)) {
                lista.add(e);
            }
        }
        return lista;
    }

    public EstadoTransformador estadoDe(String transformerId) {
        return estados.get(transformerId);
    }

    // ------------------------------------------------------------------ IStateObserver (desde IceStorm)

    public void estadoCambiado(EstadoTransformador estado, Current current) {
        recibidos.increment();
        // El contador de lecturas solo crece: un aviso atrasado (IceStorm no garantiza el orden) no pisa un
        // estado mas nuevo. Con el mismo contador (cambio de alarmas) gana el ultimo en llegar.
        estados.merge(estado.transformerId, estado, (actual, nuevo) -> nuevo.lecturas >= actual.lecturas ? nuevo : actual);
        reenviarEstado(estados.get(estado.transformerId));
    }

    public void alarmaCambiada(AlarmaDto alarma, Current current) {
        recibidos.increment();
        String zona = zonaDe(alarma.circuitId);
        for (Suscriptor s : suscriptores) {
            if (s.zonas().contains(zona)) {
                envio.execute(() -> entregar(s, () -> s.destino().alarmaCambiada(alarma)));
            }
        }
    }

    private void reenviarEstado(EstadoTransformador e) {
        for (Suscriptor s : suscriptores) {
            if (s.zonas().contains(e.zona)) {
                envio.execute(() -> entregar(s, () -> s.destino().estadoCambiado(e)));
            }
        }
    }

    private void entregar(Suscriptor s, Runnable llamada) {
        try {
            llamada.run();
            enviados.increment();
        } catch (LocalException e) {
            if (suscriptores.remove(s)) {
                Log.info("Dashboard desconectado (%s, %s): se retira su suscripcion", s.identidad(), e);
            }
        }
    }

    // ------------------------------------------------------------------ IStateFeed (registro de suscripciones)

    public void suscribir(String token, String[] zonas, IStateObserverPrx observador, Current current)
            throws AccesoDenegado {
        Sesion sesion = auth.validar(token, null);
        List<String> permitidas = GestorAutenticacion.zonasPermitidas(sesion, catalogo.zonas());
        Set<String> elegidas = new HashSet<>();
        if (zonas == null || zonas.length == 0) {
            elegidas.addAll(permitidas);
        } else {
            for (String z : zonas) {
                if (!permitidas.contains(z)) {
                    throw new AccesoDenegado("la zona '" + z + "' no esta asignada al usuario " + sesion.usuario);
                }
                elegidas.add(z);
            }
        }
        // Los avisos son oneway: un dashboard lento no frena al notificador.
        IStateObserverPrx destino = IStateObserverPrx.uncheckedCast(((ObjectPrx) observador).ice_fixed(current.con).ice_oneway());
        String identidad = com.zeroc.Ice.Util.identityToString(destino.ice_getIdentity());
        suscriptores.removeIf(s -> s.token().equals(token) && s.identidad().equals(identidad));
        suscriptores.add(new Suscriptor(token, elegidas, destino, identidad));
        Log.info("Suscripcion de %s a las zonas %s (%d suscriptores)", sesion.usuario, elegidas, suscriptores.size());
    }

    public void cancelar(String token, IStateObserverPrx observador, Current current) {
        String identidad = com.zeroc.Ice.Util.identityToString(observador.ice_getIdentity());
        suscriptores.removeIf(s -> s.token().equals(token) && s.identidad().equals(identidad));
    }

    /** Servant que recibe los avisos de IceStorm. */
    public IStateObserver comoObservador() {
        return new IStateObserver() {
            @Override
            public void estadoCambiado(EstadoTransformador estado, Current current) {
                NotificadorEstados.this.estadoCambiado(estado, current);
            }

            @Override
            public void alarmaCambiada(AlarmaDto alarma, Current current) {
                NotificadorEstados.this.alarmaCambiada(alarma, current);
            }
        };
    }

    /** Servant del registro de suscripciones (IStateFeed). */
    public IStateFeed comoFeed() {
        return new IStateFeed() {
            @Override
            public void suscribir(String token, String[] zonas, IStateObserverPrx observador, Current current)
                    throws AccesoDenegado {
                NotificadorEstados.this.suscribir(token, zonas, observador, current);
            }

            @Override
            public void cancelar(String token, IStateObserverPrx observador, Current current) {
                NotificadorEstados.this.cancelar(token, observador, current);
            }
        };
    }

    public int cantidadSuscriptores() {
        return suscriptores.size();
    }

    public long recibidos() {
        return recibidos.sum();
    }

    public long enviados() {
        return enviados.sum();
    }

    /** Resincroniza con el almacen. */
    public void refrescar(ITimeSeriesStorePrx almacen) {
        sincronizar(almacen.cargarEstados());
    }

    public void cerrar() {
        envio.shutdownNow();
    }
}
