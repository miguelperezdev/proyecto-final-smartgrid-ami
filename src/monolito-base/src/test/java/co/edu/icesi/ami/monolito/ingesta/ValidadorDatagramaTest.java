package co.edu.icesi.ami.monolito.ingesta;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.monolito.Fixtures;
import co.edu.icesi.ami.monolito.dominio.Lectura;
import org.junit.jupiter.api.Test;

class ValidadorDatagramaTest {

    private final ValidadorDatagrama validador = new ValidadorDatagrama(Fixtures.catalogo(), 50000, 100000);

    private static Lectura lectura(String meter, String trafo, double voltaje, double energia) {
        return TraductorDatagrama.aLectura(
                new Datagrama(meter, trafo, 1_735_707_600_000L, voltaje, 1.5, energia, CodigoEvento.LastGasp));
    }

    @Test
    void traduceElStructDeSlice() {
        Lectura l = lectura("SM-0001", "T-101", 120, 10);
        assertEquals(co.edu.icesi.ami.monolito.dominio.CodigoEvento.LAST_GASP, l.evento());
        assertEquals(1_735_707_600_000L, l.timestamp().toEpochMilli());
    }

    @Test
    void aceptaUnDatagramaValidoIncluidoElMacromedidor() {
        assertTrue(validador.validar(lectura("SM-0001", "T-101", 120, 10)).isEmpty());
        assertTrue(validador.validar(lectura("MACRO-T-101", "T-101", 13200, 10)).isEmpty());
    }

    @Test
    void rechazaMedidorDesconocidoOTransformadorEquivocado() {
        assertTrue(validador.validar(lectura("SM-9999", "T-101", 120, 10)).orElseThrow().contains("desconocido"));
        assertTrue(validador.validar(lectura("SM-0001", "T-102", 120, 10)).orElseThrow().contains("pertenece"));
    }

    @Test
    void rechazaValoresFueraDeRango() {
        assertTrue(validador.validar(lectura("SM-0001", "T-101", -1, 10)).isPresent());
        assertTrue(validador.validar(lectura("SM-0001", "T-101", Double.NaN, 10)).isPresent());
        assertTrue(validador.validar(lectura("SM-0001", "T-101", 120, -5)).isPresent());
    }
}
