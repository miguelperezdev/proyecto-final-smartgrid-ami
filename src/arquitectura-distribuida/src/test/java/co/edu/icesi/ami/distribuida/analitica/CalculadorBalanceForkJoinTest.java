package co.edu.icesi.ami.distribuida.analitica;

import static org.junit.jupiter.api.Assertions.assertEquals;

import co.edu.icesi.ami.distribuida.Fixtures;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.Test;

class CalculadorBalanceForkJoinTest {

    /**
     * Lector sintetico. Cada medidor acumula 1 kWh por lectura, 100 lecturas por mes; el macromedidor de T-102 inyecta
     * el doble (pierde la mitad), el de T-101 un 3 % mas que sus clientes.
     */
    private static IDataReader lector() {
        return (anio, mes, transformadores, receptor) -> {
            long filas = 0;
            double base = (mes - 1) * 1000.0;
            for (int k = 0; k < 100; k++) {
                for (String[] m : new String[][] {{"T-101", "MACRO-T-101"}, {"T-101", "SM-0001"}, {"T-101", "SM-0002"},
                        {"T-102", "MACRO-T-102"}, {"T-102", "SM-0003"}, {"T-102", "SM-0004"}}) {
                    if (transformadores != null && !transformadores.isEmpty() && !transformadores.contains(m[0])) {
                        continue;
                    }
                    double factor = m[1].equals("MACRO-T-101") ? 2.06 : m[1].equals("MACRO-T-102") ? 4.0 : 1.0;
                    receptor.fila(m[1], base + k * factor, (short) 0);
                    filas++;
                }
            }
            return filas;
        };
    }

    private static List<BalanceMensual> calcular(int paralelismo, int bloque) {
        return new CalculadorBalanceForkJoin(lector(), Fixtures.catalogo(), new ClasificacionPorUmbral(8.0),
                paralelismo, bloque).ejecutar(2025).balances();
    }

    @Test
    void producePorTransformadorYMes() {
        List<BalanceMensual> r = calcular(4, 0);
        assertEquals(24, r.size());
        BalanceMensual t101 = r.stream().filter(b -> b.mes() == 3 && b.transformerId().equals("T-101")).findFirst()
                .orElseThrow();
        assertEquals(99 * 2.06, t101.energiaInyectadaKwh(), 1e-6);
        assertEquals(2 * 99.0, t101.energiaRegistradaKwh(), 1e-6);
        assertEquals(Clasificacion.NORMAL, t101.clasificacion());
        BalanceMensual t102 = r.stream().filter(b -> b.mes() == 3 && b.transformerId().equals("T-102")).findFirst()
                .orElseThrow();
        assertEquals(Clasificacion.CRITICO, t102.clasificacion());
        assertEquals(50.0, t102.porcentajePerdidas(), 1e-6);
    }

    @Test
    void elParalelismoYElTamanoDeTareaNoCambianElResultado() {
        assertEquals(calcular(1, 0), calcular(8, 1));
        assertEquals(calcular(1, 0), calcular(3, 2));
    }

    @Test
    void elLectorRecibeSoloLosTransformadoresDeSuTarea() {
        java.util.concurrent.atomic.AtomicLong filas = new java.util.concurrent.atomic.AtomicLong();
        IDataReader contador = (a, m, ts, r) -> {
            Collection<String> pedidos = ts;
            filas.addAndGet(pedidos == null ? 0 : pedidos.size());
            return lector().leerMes(a, m, ts, r);
        };
        new CalculadorBalanceForkJoin(contador, Fixtures.catalogo(), new ClasificacionPorUmbral(8.0), 2, 1)
                .ejecutar(2025);
        assertEquals(24, filas.get());
    }
}
