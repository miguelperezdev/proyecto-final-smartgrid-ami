package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.IResultCollector;
import co.edu.icesi.ami.contrato.ResultadoTarea;
import com.zeroc.Ice.Current;

/** Servant de IResultCollector del Master: recibe el resultado de cada tarea y se lo pasa al coordinador. */
public final class ColectorResultados implements IResultCollector {

    private final CoordinadorBalance coordinador;

    public ColectorResultados(CoordinadorBalance coordinador) {
        this.coordinador = coordinador;
    }

    @Override
    public void entregar(ResultadoTarea resultado, Current current) {
        coordinador.recibir(resultado);
    }
}
