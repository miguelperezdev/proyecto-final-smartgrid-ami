package co.edu.icesi.ami.distribuida.clientes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import co.edu.icesi.ami.contrato.CodigoEvento;
import org.junit.jupiter.api.Test;

class TerminalCampoTest {

    @Test
    void aceptaLosNombresDeR12() {
        assertEquals(CodigoEvento.LastGasp, TerminalCampo.evento("LAST_GASP"));
        assertEquals(CodigoEvento.VoltageDip, TerminalCampo.evento("voltage_dip"));
        assertEquals(CodigoEvento.Tamper, TerminalCampo.evento("Tamper"));
        assertThrows(IllegalArgumentException.class, () -> TerminalCampo.evento("OTRO"));
    }
}
