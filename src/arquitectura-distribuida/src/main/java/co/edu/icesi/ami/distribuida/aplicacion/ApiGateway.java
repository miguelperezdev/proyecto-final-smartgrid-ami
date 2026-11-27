package co.edu.icesi.ami.distribuida.aplicacion;

import co.edu.icesi.ami.contrato.AccesoDenegado;
import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.AlarmaDto;
import co.edu.icesi.ami.contrato.EstadoAlarma;
import co.edu.icesi.ami.contrato.EstadoTransformador;
import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.IAPIGateway;
import co.edu.icesi.ami.contrato.IStateObserverPrx;
import co.edu.icesi.ami.contrato.IStateStream;
import co.edu.icesi.ami.contrato.IWebController;
import co.edu.icesi.ami.contrato.OperacionInvalida;
import co.edu.icesi.ami.contrato.ReporteCampo;
import co.edu.icesi.ami.contrato.ResumenCorrida;
import co.edu.icesi.ami.contrato.Sesion;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Componente API Gateway del nodo 5 (patron Proxy). Es la unica puerta de dashboards, terminales y terceros
 * (SSL, puerto 10443). Ofrece la misma interfaz que el sujeto real ({@link IWebController}, que implementa
 * ControladorWeb) y antes de delegar:
 *
 * <ul>
 * <li><b>Proxy de proteccion:</b> exige una sesion valida y comprueba que el rol del usuario permita la operacion.</li>
 * <li><b>Proxy de cache:</b> responde los indicadores y el estado del balance desde memoria durante
 *     {@code cache_s} segundos, para que los terceros no sobrecarguen al MotorPerdidas.</li>
 * </ul>
 * El flujo de estado en tiempo real ({@link IStateStream}) tambien pasa por aqui, por el mismo canal SSL.
 */
public final class ApiGateway implements IAPIGateway {

    private record Entrada(Object valor, long venceMs) {
    }

    /** Roles que pueden ejecutar cada operacion. */
    private static final Map<String, List<String>> PERMISOS = Map.of(
            "zonas", List.of("ADMIN", "OPERADOR"),
            "consultarEstado", List.of("ADMIN", "OPERADOR"),
            "consultarAlarmas", List.of("ADMIN", "OPERADOR"),
            "cambiarEstadoAlarma", List.of("ADMIN", "OPERADOR"),
            "consultarIndicadores", List.of("ADMIN", "OPERADOR", "EXTERNO"),
            "ejecutarBalance", List.of("ADMIN"),
            "estadoBalance", List.of("ADMIN", "OPERADOR", "EXTERNO"),
            "reportarEventoCampo", List.of("ADMIN", "CAMPO"),
            "suscribir", List.of("ADMIN", "OPERADOR"));

    private final GestorAutenticacion auth;
    private final IWebController real;
    private final NotificadorEstados notificador;
    private final long cacheMs;
    private final Map<String, Entrada> cache = new ConcurrentHashMap<>();
    private final LongAdder aciertos = new LongAdder();
    private final LongAdder fallos = new LongAdder();

    public ApiGateway(GestorAutenticacion auth, IWebController real, NotificadorEstados notificador, int cacheSegundos) {
        this.auth = auth;
        this.real = real;
        this.notificador = notificador;
        this.cacheMs = cacheSegundos * 1000L;
    }

    /** Valida la sesion y el permiso del rol. Devuelve la sesion. */
    private Sesion autorizar(String token, String operacion) throws AccesoDenegado {
        Sesion s = auth.validar(token, null);
        if (!PERMISOS.get(operacion).contains(s.rol)) {
            Log.error("Acceso denegado: %s (%s) intento %s", s.usuario, s.rol, operacion);
            throw new AccesoDenegado("el rol " + s.rol + " no puede ejecutar " + operacion);
        }
        return s;
    }

    public long aciertosCache() {
        return aciertos.sum();
    }

    public long fallosCache() {
        return fallos.sum();
    }

    // ------------------------------------------------------------------ sesion

    @Override
    public String iniciarSesion(String usuario, String clave, Current current) throws AccesoDenegado {
        return auth.iniciarSesion(usuario, clave, null);
    }

    @Override
    public void cerrarSesion(String token, Current current) {
        auth.cerrarSesion(token, null);
    }

    // ------------------------------------------------------------------ IWebController

    @Override
    public String[] zonas(String token, Current current) throws AccesoDenegado {
        autorizar(token, "zonas");
        return real.zonas(token, current);
    }

    @Override
    public EstadoTransformador[] consultarEstado(String token, String zona, Current current) throws AccesoDenegado {
        autorizar(token, "consultarEstado");
        return real.consultarEstado(token, zona, current);
    }

    @Override
    public AlarmaDto[] consultarAlarmas(String token, String zona, Current current) throws AccesoDenegado {
        autorizar(token, "consultarAlarmas");
        return real.consultarAlarmas(token, zona, current);
    }

    @Override
    public void cambiarEstadoAlarma(String token, long idAlarma, EstadoAlarma nuevo, Current current)
            throws AccesoDenegado, OperacionInvalida {
        autorizar(token, "cambiarEstadoAlarma");
        real.cambiarEstadoAlarma(token, idAlarma, nuevo, current);
    }

    @Override
    public FilaBalance[] consultarIndicadores(String token, int anio, int mes, Current current)
            throws AccesoDenegado, OperacionInvalida {
        Sesion s = autorizar(token, "consultarIndicadores");
        // La clave incluye lo que cambia la respuesta: el recorte por zonas del operador.
        String clave = "indicadores|" + anio + "|" + mes + "|" + s.rol + "|" + String.join(",", s.zonas);
        Entrada e = cache.get(clave);
        if (e != null && e.venceMs() > System.currentTimeMillis()) {
            aciertos.increment();
            return (FilaBalance[]) e.valor();
        }
        fallos.increment();
        FilaBalance[] filas = real.consultarIndicadores(token, anio, mes, current);
        if (cacheMs > 0) {
            cache.put(clave, new Entrada(filas, System.currentTimeMillis() + cacheMs));
        }
        return filas;
    }

    @Override
    public long ejecutarBalance(String token, int anio, Current current) throws AccesoDenegado, OperacionInvalida {
        autorizar(token, "ejecutarBalance");
        // Un balance nuevo invalida los indicadores cacheados.
        cache.clear();
        return real.ejecutarBalance(token, anio, current);
    }

    @Override
    public ResumenCorrida estadoBalance(String token, Current current) throws AccesoDenegado {
        autorizar(token, "estadoBalance");
        return real.estadoBalance(token, current);
    }

    @Override
    public Ack reportarEventoCampo(String token, ReporteCampo reporte, Current current)
            throws AccesoDenegado, OperacionInvalida {
        autorizar(token, "reportarEventoCampo");
        return real.reportarEventoCampo(token, reporte, current);
    }

    // ------------------------------------------------------------------ IStateStream

    /** Servant del flujo de estado: valida la sesion y delega en el NotificadorEstados. */
    public IStateStream stream() {
        return new IStateStream() {
            @Override
            public void suscribir(String token, String[] zonas, IStateObserverPrx observador, Current current)
                    throws AccesoDenegado {
                autorizar(token, "suscribir");
                notificador.suscribir(token, zonas, observador, current);
            }

            @Override
            public void cancelar(String token, IStateObserverPrx observador, Current current) {
                notificador.cancelar(token, observador, current);
            }
        };
    }
}
