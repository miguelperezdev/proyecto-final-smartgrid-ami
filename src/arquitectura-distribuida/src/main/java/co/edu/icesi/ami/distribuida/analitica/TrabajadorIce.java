package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.IResultCollectorPrx;
import co.edu.icesi.ami.contrato.ITaskAssignPrx;
import co.edu.icesi.ami.contrato.TareaBalance;
import com.zeroc.Ice.LocalException;
import com.zeroc.Ice.SocketException;

/** Worker alcanzable por Ice: el Master lo llama por ITaskAssign y le pasa su propio IResultCollector. */
public final class TrabajadorIce implements TrabajadorRemoto {

    private final String nombre;
    private final ITaskAssignPrx proxy;
    private final IResultCollectorPrx colector;

    public TrabajadorIce(String nombre, ITaskAssignPrx proxy, IResultCollectorPrx colector) {
        this.nombre = nombre;
        this.proxy = proxy;
        this.colector = colector;
    }

    @Override
    public String nombre() {
        return nombre;
    }

    @Override
    public boolean asignar(TareaBalance tarea) {
        return proxy.asignar(tarea, colector);
    }

    @Override
    public boolean vivo() {
        try {
            proxy.ice_invocationTimeout(2000).ice_ping();
            return true;
        } catch (SocketException e) {
            return false; // conexion rechazada o perdida: el proceso no esta
        } catch (LocalException e) {
            return true; // por ejemplo un tiempo de espera: ante la duda decide el plazo de la tarea
        }
    }
}
