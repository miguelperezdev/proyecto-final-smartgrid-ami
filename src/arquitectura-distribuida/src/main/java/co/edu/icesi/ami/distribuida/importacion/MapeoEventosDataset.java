package co.edu.icesi.ami.distribuida.importacion;

import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import java.util.Map;
import java.util.Optional;

/**
 * Adapter entre los codigos de evento del dataset de los profesores y los del contrato R12.
 *
 * <pre>
 * NORMAL       -> NORMAL
 * VOLTAGE_SAG  -> VOLTAGE_DIP
 * TAMPER_ALARM -> TAMPER
 * </pre>
 *
 * OVERLOAD y LAST_GASP no aparecen en el dataset; solo los genera el simulador.
 * Tambien se aceptan los nombres del contrato por si una fuente ya viene traducida.
 */
public final class MapeoEventosDataset {

    private static final Map<String, CodigoEvento> TABLA = Map.of(
            "NORMAL", CodigoEvento.NORMAL,
            "VOLTAGE_SAG", CodigoEvento.VOLTAGE_DIP,
            "TAMPER_ALARM", CodigoEvento.TAMPER,
            "VOLTAGE_DIP", CodigoEvento.VOLTAGE_DIP,
            "OVERLOAD", CodigoEvento.OVERLOAD,
            "LAST_GASP", CodigoEvento.LAST_GASP,
            "TAMPER", CodigoEvento.TAMPER);

    private MapeoEventosDataset() {
    }

    /** Devuelve vacio si el codigo no se reconoce; el importador lo cuenta como rechazado. */
    public static Optional<CodigoEvento> traducir(String codigoDataset) {
        if (codigoDataset == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(TABLA.get(codigoDataset.trim().toUpperCase()));
    }
}
