package co.edu.icesi.ami.distribuida.analitica;

import java.sql.SQLException;
import java.util.Collection;

/** Interfaz IDataReader del diagrama: lo que ofrece LectorDataSet al MotorPerdidas. */
public interface IDataReader {

    /** Recibe una lectura del historico (solo lo que necesita el balance). */
    @FunctionalInterface
    interface ReceptorFilas {
        void fila(String meterId, double energiaKwh, short codigoEvento);
    }

    /**
     * Recorre las lecturas de un mes de las transformadores indicados (todas si la coleccion es nula o vacia).
     * Devuelve cuantas filas entrego.
     */
    long leerMes(int anio, int mes, Collection<String> transformadores, ReceptorFilas receptor) throws SQLException;
}
