package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.TareaBalance;

/** Lo que el Master necesita de un Worker: la interfaz ITaskAssign vista como un objeto Java (se prueba sin red). */
public interface TrabajadorRemoto {

    String nombre();

    /** Ofrece la tarea. {@code false} = el Worker no la acepto (ocupado). Lanza si no se pudo contactar. */
    boolean asignar(TareaBalance tarea);

    /** {@code false} solo si consta que no se puede conectar con el Worker; lento u ocupado sigue vivo. */
    default boolean vivo() {
        return true;
    }
}
