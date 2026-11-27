package co.edu.icesi.ami.distribuida.analitica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ValidadorContraReferenciaTest {

    @TempDir
    Path tmp;

    private List<ValidadorContraReferencia.Referencia> referencia() throws IOException {
        Path csv = tmp.resolve("ref.csv");
        Files.writeString(csv, """
                mes,nombre_mes,circuit_id,transformer_id,energia_inyectada_kwh,energia_registrada_medidores_kwh,perdidas_totales_kwh,porcentaje_perdidas,clasificacion_analitica
                1,January,MT-01,T-101,1000.0,970.0,30.0,3.0,NORMAL (Pérdidas técnicas operativas)
                1,January,MT-01,T-102,1000.0,800.0,200.0,20.0,ALTO RIESGO (Pérdidas no técnicas / Fraude severo)
                2,February,MT-01,T-101,1000.0,970.0,30.0,3.0,NORMAL (Pérdidas técnicas operativas)
                """);
        return ValidadorContraReferencia.leerReferencia(csv);
    }

    @Test
    void apruebaDiferenciasDentroDeLaToleranciaYOmiteMesesNoCalculados() throws IOException {
        List<BalanceMensual> calc = List.of(
                new BalanceMensual(2025, 1, "T-101", "MT-01", 999.99, 969.99, 0, Clasificacion.NORMAL),
                new BalanceMensual(2025, 1, "T-102", "MT-01", 1000.0, 800.0, 0, Clasificacion.CRITICO));
        var inf = ValidadorContraReferencia.comparar(referencia(), calc, 0.01);
        assertEquals(2, inf.comparaciones().size());
        assertEquals(1, inf.omitidas());
        assertTrue(inf.aprobado());
    }

    @Test
    void fallaSiLaClasificacionNoCoincide() throws IOException {
        List<BalanceMensual> calc = List.of(
                new BalanceMensual(2025, 1, "T-101", "MT-01", 1000.0, 970.0, 0, Clasificacion.NORMAL),
                new BalanceMensual(2025, 1, "T-102", "MT-01", 1000.0, 800.0, 0, Clasificacion.NORMAL));
        assertFalse(ValidadorContraReferencia.comparar(referencia(), calc, 0.01).aprobado());
    }

    @Test
    void fallaSiLaEnergiaSaleDeLaTolerancia() throws IOException {
        List<BalanceMensual> calc = List.of(
                new BalanceMensual(2025, 1, "T-101", "MT-01", 1001.0, 970.0, 0, Clasificacion.NORMAL),
                new BalanceMensual(2025, 1, "T-102", "MT-01", 1000.0, 800.0, 0, Clasificacion.CRITICO));
        var inf = ValidadorContraReferencia.comparar(referencia(), calc, 0.01);
        assertEquals(1, inf.correctas());
    }
}
