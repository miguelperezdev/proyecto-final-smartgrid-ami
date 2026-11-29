package co.edu.icesi.ami.distribuida.worker;

import co.edu.icesi.ami.contrato.RangoMedidor;
import java.io.IOException;
import java.util.Collection;
import java.util.List;

/**
 * Interfaz IPartitionLoader del diagrama (nodo 6): lo que ofrece LectorDataSet a WorkerPerdidas.
 * Una particion es un mes del historico, opcionalmente filtrada por medidores.
 */
public interface IPartitionLoader {

    /** Recibe una lectura del historico (solo lo que necesita el balance). */
    @FunctionalInterface
    interface ReceptorFilas {
        void fila(String meterId, double energiaKwh, short codigoEvento);
    }

    /**
     * Recorre las lecturas de un mes de los medidores indicados (todas si la coleccion es nula o vacia).
     * Devuelve cuantas filas entrego.
     */
    long leerParticion(int anio, int mes, Collection<String> medidores, ReceptorFilas receptor) throws IOException;

    /**
     * Cargador que ya sabe calcular el minimo y el maximo de cada medidor sin entregar fila por fila
     * (la copia columnar local). WorkerPerdidas lo usa en lugar de recorrer con un receptor.
     */
    interface CalculaRangos extends IPartitionLoader {
        List<RangoMedidor> rangos(int anio, int mes, Collection<String> medidores);
    }
}
