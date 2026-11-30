package co.edu.icesi.ami.distribuida.mensajeria;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.Mensaje;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ColaDurableTest {

    @TempDir
    Path dir;

    private static Datagrama d(String medidor, long ts) {
        return new Datagrama(medidor, "T-101", ts, 120.0, 1.0, 10.0, CodigoEvento.Normal);
    }

    @Test
    void confirmarSacaElMensajeDeLaCola() throws Exception {
        try (ColaDurable c = new ColaDurable("telemetria", dir, true, 60_000, 3, 100, null)) {
            c.esperarDurable(c.encolar(List.of(d("SM-1", 1), d("SM-2", 2))));
            List<Mensaje> tomados = c.tomar(10, 0);
            assertEquals(2, tomados.size());
            assertEquals(0, c.pendientes());
            assertEquals(2, c.enProceso());
            c.confirmar(tomados.stream().mapToLong(m -> m.id).toArray());
            assertEquals(0, c.enProceso());
        }
    }

    @Test
    void loNoConfirmadoSobreviveAUnReinicio() throws Exception {
        try (ColaDurable c = new ColaDurable("telemetria", dir, true, 60_000, 3, 100, null)) {
            c.esperarDurable(c.encolar(List.of(d("SM-1", 1), d("SM-2", 2), d("SM-3", 3))));
            List<Mensaje> tomados = c.tomar(1, 0);
            c.confirmar(new long[] {tomados.get(0).id});
        }
        // "Caida" del proceso: se reabre el diario y solo quedan los dos sin confirmar.
        try (ColaDurable c = new ColaDurable("telemetria", dir, true, 60_000, 3, 100, null)) {
            assertEquals(2, c.pendientes());
            List<Mensaje> tomados = c.tomar(10, 0);
            assertEquals(List.of("SM-2", "SM-3"), tomados.stream().map(m -> m.datagrama.meterId).sorted().toList());
        }
    }

    @Test
    void trasLosReintentosElMensajeVaALaColaDeMuertos() throws Exception {
        try (ColaDurable muertos = new ColaDurable("muertos", dir, true, 60_000, 1, 100, null);
                ColaDurable c = new ColaDurable("telemetria", dir, true, 60_000, 2, 100, muertos)) {
            c.esperarDurable(c.encolar(List.of(d("SM-1", 1))));
            for (int i = 0; i < 2; i++) {
                Mensaje m = c.tomar(1, 0).get(0);
                c.rechazar(new long[] {m.id}, "falla");
            }
            assertEquals(0, c.pendientes());
            assertEquals(0, c.enProceso());
            assertEquals(1, muertos.pendientes());
            assertEquals(1, c.muertosTotal.sum());
        }
    }

    @Test
    void unMensajeVencidoVuelveAlaCola() throws Exception {
        try (ColaDurable c = new ColaDurable("telemetria", dir, true, 20, 5, 100, null)) {
            c.esperarDurable(c.encolar(List.of(d("SM-1", 1))));
            assertEquals(1, c.tomar(1, 0).size());
            Thread.sleep(60);
            c.recuperarVencidos();
            assertEquals(1, c.pendientes());
            assertTrue(c.tomar(1, 0).get(0).intentos >= 1);
        }
    }

    @Test
    void unaEscrituraCortadaSeIgnoraYLoNuevoSeSigueGuardando() throws Exception {
        try (ColaDurable c = new ColaDurable("telemetria", dir, true, 60_000, 3, 100, null)) {
            c.esperarDurable(c.encolar(List.of(d("SM-1", 1), d("SM-2", 2))));
        }
        // Caida a mitad de la ultima escritura: la cola de la carga del segundo registro quedo en ceros.
        Path archivo = dir.resolve("telemetria.log");
        byte[] bytes = java.nio.file.Files.readAllBytes(archivo);
        int fin = bytes.length - 1;
        while (bytes[fin] == 0) {
            fin--;
        }
        java.util.Arrays.fill(bytes, fin - 12, fin + 1, (byte) 0);
        java.nio.file.Files.write(archivo, bytes);
        try (ColaDurable c = new ColaDurable("telemetria", dir, true, 60_000, 3, 100, null)) {
            assertEquals(1, c.pendientes());
            c.esperarDurable(c.encolar(List.of(d("SM-3", 3))));
        }
        try (ColaDurable c = new ColaDurable("telemetria", dir, true, 60_000, 3, 100, null)) {
            assertEquals(List.of("SM-1", "SM-3"),
                    c.tomar(10, 0).stream().map(m -> m.datagrama.meterId).sorted().toList());
        }
    }
}
