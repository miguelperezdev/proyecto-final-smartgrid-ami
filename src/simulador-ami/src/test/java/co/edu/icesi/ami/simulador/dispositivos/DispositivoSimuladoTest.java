package co.edu.icesi.ami.simulador.dispositivos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.simulador.config.ConfiguracionSimulador.Evento;
import java.util.Random;
import org.junit.jupiter.api.Test;

class DispositivoSimuladoTest {

    @Test
    void timestampsEstrictamenteCrecientesYEnergiaNoDecreciente() {
        Random azar = new Random(1);
        DispositivoSimulado d = new DispositivoSimulado("SM-0001", "T-101", false, 30, azar);
        Datagrama a = d.siguiente(Evento.NORMAL, 1000, azar);
        Datagrama b = d.siguiente(Evento.NORMAL, 1000, azar);
        Datagrama c = d.siguiente(Evento.NORMAL, 900, azar);
        assertTrue(b.timestampMs > a.timestampMs);
        assertTrue(c.timestampMs > b.timestampMs);
        assertTrue(b.cumulativeKwh >= a.cumulativeKwh);
        assertEquals("T-101", a.transformerId);
    }

    @Test
    void lastGaspTieneVoltajeCeroYCodigoDelContrato() {
        Random azar = new Random(2);
        Datagrama d = new DispositivoSimulado("SM-0001", "T-101", false, 30, azar)
                .siguiente(Evento.LAST_GASP, 5000, azar);
        assertEquals(0.0, d.voltageRms);
        assertEquals(CodigoEvento.LastGasp, d.eventCode);
    }

    @Test
    void elMacromedidorSoloAdmiteNormalYSobrecarga() {
        DispositivoSimulado m = new DispositivoSimulado("MACRO-T-101", "T-101", true, 30, new Random(3));
        assertTrue(m.admite(Evento.NORMAL));
        assertTrue(m.admite(Evento.OVERLOAD));
        assertFalse(m.admite(Evento.LAST_GASP));
        assertFalse(m.admite(Evento.TAMPER));
    }
}
