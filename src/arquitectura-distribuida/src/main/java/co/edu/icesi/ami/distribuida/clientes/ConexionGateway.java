package co.edu.icesi.ami.distribuida.clientes;

import co.edu.icesi.ami.contrato.AccesoDenegado;
import co.edu.icesi.ami.contrato.IAPIGatewayPrx;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.util.ArranqueIce;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.ObjectPrx;

/** Conexion SSL al API Gateway con inicio de sesion. La usan el dashboard, la terminal y el cliente externo. */
public final class ConexionGateway implements AutoCloseable {

    public final Communicator comunicador;
    public final IAPIGatewayPrx gateway;
    private final String endpoints;
    public String token;

    public ConexionGateway(Configuracion cfg, boolean conexionPersistente) {
        // Los dashboards reciben avisos por la misma conexion: no deben cerrarse por inactividad.
        Configuracion c = cfg;
        this.comunicador = ArranqueIce.crear(c, "clientes", true, false);
        if (conexionPersistente) {
            comunicador.getProperties().setProperty("Ice.ACM.Client.Timeout", "0");
        }
        String proxy = ArranqueIce.endpoint(cfg, cfg.texto("clientes.gateway", "IAPIGateway:ssl -h localhost -p 10443"));
        this.endpoints = proxy.substring(proxy.indexOf(':') + 1);
        this.gateway = IAPIGatewayPrx.checkedCast(comunicador.stringToProxy(proxy));
        if (gateway == null) {
            throw new IllegalStateException("No hay un IAPIGateway en " + proxy);
        }
    }

    /** Proxy de otra identidad del mismo gateway (por ejemplo IStateStream). */
    public ObjectPrx proxy(String identidad) {
        return comunicador.stringToProxy(identidad + ":" + endpoints);
    }

    public String iniciarSesion(String usuario, String clave) throws AccesoDenegado {
        token = gateway.iniciarSesion(usuario, clave);
        return token;
    }

    @Override
    public void close() {
        try {
            if (token != null) {
                gateway.cerrarSesion(token);
            }
        } catch (RuntimeException ignorada) {
            // el servidor puede haber caido
        }
        comunicador.destroy();
    }
}
