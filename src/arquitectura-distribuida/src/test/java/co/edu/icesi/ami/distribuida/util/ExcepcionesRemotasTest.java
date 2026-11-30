package co.edu.icesi.ami.distribuida.util;

import static org.junit.jupiter.api.Assertions.assertThrows;

import co.edu.icesi.ami.contrato.AccesoDenegado;
import co.edu.icesi.ami.contrato.ISessionAuthPrx;
import co.edu.icesi.ami.distribuida.aplicacion.GestorAutenticacion;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.ObjectAdapter;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Dos comunicadores reales por TCP: la excepcion del contrato debe llegar al cliente con su tipo. */
class ExcepcionesRemotasTest {

    @Test
    void unaExcepcionDelContratoLlegaConSuTipo() {
        Configuracion cfg = new Configuracion(Map.of(), Map.of());
        try (Communicator servidor = ArranqueIce.crear(cfg, "prueba");
                Communicator cliente = ArranqueIce.crear(cfg, "prueba")) {
            ObjectAdapter a = servidor.createObjectAdapterWithEndpoints("P", "tcp -h 127.0.0.1");
            String proxy = a.add(new GestorAutenticacion(nombre -> new co.edu.icesi.ami.contrato.CuentaUsuario[0], 1), com.zeroc.Ice.Util.stringToIdentity("auth")).toString();
            a.activate();
            ISessionAuthPrx remoto = ISessionAuthPrx.uncheckedCast(cliente.stringToProxy(proxy));
            assertThrows(AccesoDenegado.class, () -> remoto.validar("no-existe"));
        }
    }
}
