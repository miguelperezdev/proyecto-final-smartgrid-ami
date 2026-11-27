package co.edu.icesi.ami.distribuida.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class LectorCsvTest {

    @Test
    void separaCamposSimplesYEntreComillas() {
        assertEquals(List.of("a", "b, c", "d \"x\"", ""), LectorCsv.separar("a,\"b, c\",\"d \"\"x\"\"\","));
    }

    @Test
    void respetaParentesisYBarrasDeLasZonasReales() {
        List<String> campos = LectorCsv.separar(
                "MT-01,Circuito MT-01 Norte 13.2kV,SUB-MUNICIPAL-01,Comuna 2 (Granada / Santa Monica),13.2");
        assertEquals(5, campos.size());
        assertEquals("Comuna 2 (Granada / Santa Monica)", campos.get(3));
    }
}
