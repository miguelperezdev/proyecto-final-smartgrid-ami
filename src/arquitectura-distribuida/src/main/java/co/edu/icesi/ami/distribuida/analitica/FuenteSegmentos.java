package co.edu.icesi.ami.distribuida.analitica;

import java.util.List;

/**
 * Lector del historico que entrega el anio ya separado en segmentos (un medidor en un mes) que se pueden calcular de
 * forma independiente: cada segmento es una tarea hoja del Fork/Join.
 */
public interface FuenteSegmentos extends IDataReader {

    /** Resultado de recorrer todas las lecturas de un segmento. */
    record Rango(String meterId, int mes, double min, double max, long filas, int alarmasTamper) {
    }

    interface Segmento {
        /** Recorre todas las lecturas del segmento. */
        Rango calcular();
    }

    List<Segmento> segmentos(int anio);
}
