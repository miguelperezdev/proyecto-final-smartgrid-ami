package co.edu.icesi.ami.simulador.fiabilidad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PersistirDatagramasEmisorTest {

    @TempDir
    Path dir;

    private static Datagrama d(String medidor, long ts) {
        return new Datagrama(medidor, "T-101", ts, 119.7, 1.25, 1234.5678901, CodigoEvento.Tamper);
    }

    private PersistirDatagramasEmisor abrir() throws IOException {
        return new PersistirDatagramasEmisor(dir.resolve("criticos.log"), 3);
    }

    @Test
    void loNoConfirmadoSobreviveYConservaTodosLosCampos() throws Exception {
        try (PersistirDatagramasEmisor diario = abrir()) {
            diario.guardar(List.of(d("SM-1", 1), d("SM-2", 2), d("SM-3", 3)));
            diario.confirmar(d("SM-2", 2));
        }
        try (PersistirDatagramasEmisor diario = abrir()) {
            assertEquals(List.of(d("SM-1", 1), d("SM-3", 3)), diario.pendientes());
        }
    }

    @Test
    void unaLineaCortadaSeIgnoraYSeSiguePudiendoGuardar() throws Exception {
        try (PersistirDatagramasEmisor diario = abrir()) {
            diario.guardar(List.of(d("SM-1", 1)));
        }
        Files.writeString(dir.resolve("criticos.log"), "G\tSM-9\tT-1", StandardOpenOption.APPEND);
        try (PersistirDatagramasEmisor diario = abrir()) {
            diario.guardar(List.of(d("SM-2", 2)));
        }
        try (PersistirDatagramasEmisor diario = abrir()) {
            assertEquals(List.of(d("SM-1", 1), d("SM-2", 2)), diario.pendientes());
        }
    }

    @Test
    void seApartaTrasTresRechazosAunqueHayaReiniciosYNoSePierde() throws Exception {
        try (PersistirDatagramasEmisor diario = abrir()) {
            diario.guardar(List.of(d("SM-1", 1)));
            assertFalse(diario.rechazar(d("SM-1", 1), "cola llena"));
        }
        try (PersistirDatagramasEmisor diario = abrir()) {
            assertFalse(diario.rechazar(d("SM-1", 1), "cola llena"));
        }
        try (PersistirDatagramasEmisor diario = abrir()) {
            assertTrue(diario.rechazar(d("SM-1", 1), "medidor desconocido"));
            assertTrue(diario.pendientes().isEmpty());
        }
        assertTrue(Files.readString(dir.resolve("criticos.log.rechazados")).contains("medidor desconocido"));
    }

    @Test
    void dosProcesosNoCompartenElDiario() throws Exception {
        try (PersistirDatagramasEmisor diario = abrir()) {
            assertThrows(IOException.class, this::abrir);
        }
        abrir().close();
    }
}
