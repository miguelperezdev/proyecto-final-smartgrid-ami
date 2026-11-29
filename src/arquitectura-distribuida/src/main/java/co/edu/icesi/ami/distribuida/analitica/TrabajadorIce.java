package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.IResultCollectorPrx;
import co.edu.icesi.ami.contrato.ITaskAssignPrx;
import co.edu.icesi.ami.contrato.TareaBalance;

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
}
