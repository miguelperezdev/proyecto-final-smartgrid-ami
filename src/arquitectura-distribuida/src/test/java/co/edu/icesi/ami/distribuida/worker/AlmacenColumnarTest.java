package co.edu.icesi.ami.distribuida.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import co.edu.icesi.ami.contrato.RangoMedidor;
import co.edu.icesi.ami.contrato.ResultadoTarea;
import co.edu.icesi.ami.contrato.TareaBalance;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AlmacenColumnarTest {

    private static final String[] MEDIDORES = {"MACRO-T-101", "SM-0001", "SM-0002", "MACRO-T-102", "SM-0003",
            "SM-0004"};

    /** Lecturas desordenadas e intercaladas, con mas de un bloque por medidor y algunas alarmas TAMPER. */
    private static IPartitionLoader origen() {
        return (anio, mes, medidores, receptor) -> {
            Random azar = new Random(mes);
            long filas = 0;
            for (int k = 0; k < 9000; k++) {
                for (String m : MEDIDORES) {
                    double valor = azar.nextDouble() * (m.startsWith("MACRO") ? 5000 : 1000);
                    if (medidores != null && !medidores.isEmpty() && !medidores.contains(m)) {
                        continue;
                    }
                    short codigo = m.equals("SM-0003") && k % 1000 == 0 ? (short) 4 : 0;
                    receptor.fila(m, valor, codigo);
                    filas++;
                }
            }
            return filas;
        };
    }

    private static List<RangoMedidor> ordenados(List<RangoMedidor> rangos) {
        return rangos.stream().sorted(Comparator.comparing(r -> r.meterId)).toList();
    }

    /** El Worker calcula igual con la copia columnar (CalculaRangos) que recorriendo fila por fila el origen. */
    private static ResultadoTarea tarea(IPartitionLoader fuente, int mes, String... medidores) {
        TareaBalance t = new TareaBalance(1, mes, 2025, mes, new String[0], medidores);
        return new WorkerPerdidas("w", anio -> fuente, 1).ejecutar(t);
    }

    @Test
    void daExactamenteLoMismoQueElOrigen(@TempDir Path dir) throws Exception {
        assertEquals(12 * 9000 * 6, AlmacenColumnar.construir(origen(), dir, 2025, 7, 3));
        assertEquals(7, AlmacenColumnar.version(dir, 2025));
        try (AlmacenColumnar almacen = AlmacenColumnar.abrir(dir, 2025, true)) {
            for (int mes : new int[] {1, 6, 12}) {
                ResultadoTarea directo = tarea(almacen, mes, MEDIDORES);
                ResultadoTarea porFilas = tarea(origen(), mes, MEDIDORES);
                assertEquals(porFilas.filasLeidas, directo.filasLeidas);
                for (int i = 0; i < MEDIDORES.length; i++) {
                    RangoMedidor a = ordenados(Arrays.asList(directo.rangos)).get(i);
                    RangoMedidor b = ordenados(Arrays.asList(porFilas.rangos)).get(i);
                    assertEquals(b.meterId, a.meterId);
                    assertEquals(b.min, a.min, 0.0);
                    assertEquals(b.max, a.max, 0.0);
                    assertEquals(b.filas, a.filas);
                    assertEquals(b.alarmasTamper, a.alarmasTamper);
                }
            }
            assertEquals(9, almacen.rangos(2025, 3, Set.of("SM-0003")).get(0).alarmasTamper);
            assertThrows(IllegalArgumentException.class, () -> almacen.rangos(2024, 1, null));
        }
    }

    @Test
    void soloDevuelveLosMedidoresPedidos(@TempDir Path dir) throws Exception {
        AlmacenColumnar.construir(origen(), dir, 2025, 1, 2);
        try (AlmacenColumnar almacen = AlmacenColumnar.abrir(dir, 2025, false)) {
            assertEquals(2, almacen.rangos(2025, 4, Set.of("SM-0001", "MACRO-T-102")).size());
            long[] contadas = {0};
            almacen.leerParticion(2025, 4, Set.of("SM-0002"), (m, e, c) -> contadas[0]++);
            assertEquals(9000, contadas[0]);
        }
    }

    @Test
    void unArchivoTruncadoNoSeAcepta(@TempDir Path dir) throws Exception {
        AlmacenColumnar.construir(origen(), dir, 2025, 1, 2);
        try (FileChannel c = FileChannel.open(dir.resolve("2025/mes-05.col"), StandardOpenOption.WRITE)) {
            c.truncate(c.size() - 100);
        }
        assertThrows(IOException.class, () -> AlmacenColumnar.abrir(dir, 2025, false));
    }

    @Test
    void sinManifiestoNoHayAlmacen(@TempDir Path dir) throws Exception {
        assertEquals(-1, AlmacenColumnar.version(dir, 2025));
    }
}
