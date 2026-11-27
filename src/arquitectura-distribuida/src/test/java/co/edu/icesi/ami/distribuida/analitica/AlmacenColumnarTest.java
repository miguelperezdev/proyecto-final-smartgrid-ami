package co.edu.icesi.ami.distribuida.analitica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import co.edu.icesi.ami.distribuida.Fixtures;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AlmacenColumnarTest {

    /** Lecturas desordenadas e intercaladas, con mas de un bloque por medidor y algunas alarmas TAMPER. */
    private static IDataReader origen() {
        return (anio, mes, transformadores, receptor) -> {
            Random azar = new Random(mes);
            String[][] medidores = {{"T-101", "MACRO-T-101"}, {"T-101", "SM-0001"}, {"T-101", "SM-0002"},
                    {"T-102", "MACRO-T-102"}, {"T-102", "SM-0003"}, {"T-102", "SM-0004"}};
            long filas = 0;
            for (int k = 0; k < 9000; k++) {
                for (String[] m : medidores) {
                    if (transformadores != null && !transformadores.isEmpty() && !transformadores.contains(m[0])) {
                        continue;
                    }
                    short codigo = m[1].equals("SM-0003") && k % 1000 == 0 ? (short) 4 : 0;
                    receptor.fila(m[1], azar.nextDouble() * (m[1].startsWith("MACRO") ? 5000 : 1000), codigo);
                    filas++;
                }
            }
            return filas;
        };
    }

    private static List<BalanceMensual> calcular(IDataReader lector, int paralelismo) {
        return new CalculadorBalanceForkJoin(lector, Fixtures.catalogo(), new ClasificacionPorUmbral(8.0),
                paralelismo, 0).ejecutar(2025).balances();
    }

    @Test
    void daExactamenteElMismoBalanceQueElOrigen(@TempDir Path dir) throws Exception {
        assertEquals(12 * 9000 * 6, AlmacenColumnar.construir(origen(), dir, 2025, 7, 3));
        assertEquals(7, AlmacenColumnar.version(dir, 2025));
        try (AlmacenColumnar almacen = AlmacenColumnar.abrir(dir, 2025, true)) {
            List<BalanceMensual> esperado = calcular(origen(), 2);
            assertEquals(esperado, calcular(almacen, 1));
            assertEquals(esperado, calcular(almacen, 8));
            assertEquals(9, esperado.stream().filter(b -> b.transformerId().equals("T-102")).findFirst()
                    .orElseThrow().alarmasTamper());
            assertThrows(IllegalArgumentException.class, () -> almacen.segmentos(2024));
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
