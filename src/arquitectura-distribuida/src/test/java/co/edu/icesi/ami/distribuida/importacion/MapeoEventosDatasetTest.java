package co.edu.icesi.ami.distribuida.importacion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import org.junit.jupiter.api.Test;

class MapeoEventosDatasetTest {

    @Test
    void traduceLosTresCodigosRealesDelDataset() {
        assertEquals(CodigoEvento.NORMAL, MapeoEventosDataset.traducir("NORMAL").orElseThrow());
        assertEquals(CodigoEvento.VOLTAGE_DIP, MapeoEventosDataset.traducir("VOLTAGE_SAG").orElseThrow());
        assertEquals(CodigoEvento.TAMPER, MapeoEventosDataset.traducir("TAMPER_ALARM").orElseThrow());
    }

    @Test
    void aceptaLosNombresDelContrato() {
        assertEquals(CodigoEvento.LAST_GASP, MapeoEventosDataset.traducir("LAST_GASP").orElseThrow());
        assertEquals(CodigoEvento.OVERLOAD, MapeoEventosDataset.traducir(" overload ").orElseThrow());
    }

    @Test
    void rechazaCodigosDesconocidos() {
        assertTrue(MapeoEventosDataset.traducir("POWER_SURGE").isEmpty());
        assertTrue(MapeoEventosDataset.traducir(null).isEmpty());
    }

    @Test
    void soloLastGaspYTamperSonCriticos() {
        for (CodigoEvento e : CodigoEvento.values()) {
            assertEquals(e == CodigoEvento.LAST_GASP || e == CodigoEvento.TAMPER, e.esCritico(), e.name());
            assertEquals(e, CodigoEvento.desdeCodigo(e.codigo()));
        }
    }
}
