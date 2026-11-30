package co.edu.icesi.ami.simulador.dispositivos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class TerminalCampoTest {

    private final DispositivoSimulado cliente = new DispositivoSimulado("SM-1", "T-1", false, 30, new Random(1));
    private final DispositivoSimulado macro = new DispositivoSimulado("MACRO-T-1", "T-1", true, 30, new Random(2));

    @Test
    void soloVisitaClientesYReportaTamperONormal() {
        TerminalCampo siempre = new TerminalCampo("TC-1", List.of(macro, cliente), 1.0, 7);
        TerminalCampo nunca = new TerminalCampo("TC-2", List.of(macro, cliente), 0.0, 7);
        for (int i = 0; i < 20; i++) {
            Datagrama a = siempre.reportar(1_000);
            Datagrama b = nunca.reportar(1_000);
            assertEquals("SM-1", a.meterId);
            assertEquals(CodigoEvento.Tamper, a.eventCode);
            assertEquals(CodigoEvento.Normal, b.eventCode);
        }
    }

    @Test
    void elReporteNoRepiteLaClaveDelMedidor() {
        TerminalCampo terminal = new TerminalCampo("TC-1", List.of(cliente), 1.0, 7);
        Datagrama lectura = cliente.siguiente(
                co.edu.icesi.ami.simulador.config.ConfiguracionSimulador.Evento.NORMAL, 1_000, new Random(3));
        Datagrama reporte = terminal.reportar(1_000);
        assertTrue(reporte.timestampMs > lectura.timestampMs);
        assertTrue(reporte.cumulativeKwh >= lectura.cumulativeKwh);
    }

    @Test
    void sinClientesNoHayTerminal() {
        assertThrows(IllegalArgumentException.class, () -> new TerminalCampo("TC-1", List.of(macro), 0.5, 1));
    }
}
