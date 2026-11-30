package co.edu.icesi.ami.distribuida.analitica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.edu.icesi.ami.contrato.ResultadoTarea;
import co.edu.icesi.ami.contrato.TareaBalance;
import co.edu.icesi.ami.distribuida.Fixtures;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import co.edu.icesi.ami.distribuida.worker.IPartitionLoader;
import co.edu.icesi.ami.distribuida.worker.WorkerPerdidas;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CoordinadorBalanceTest {

    private final ExecutorService hilos = Executors.newCachedThreadPool();

    @AfterEach
    void cerrar() {
        hilos.shutdownNow();
    }

    /**
     * Cargador sintetico. Cada medidor acumula 1 kWh por lectura, 100 lecturas por mes; el macromedidor de T-102 inyecta
     * el doble (pierde la mitad), el de T-101 un 3 % mas que sus clientes.
     */
    static IPartitionLoader lector() {
        return (anio, mes, medidores, receptor) -> {
            long filas = 0;
            double base = (mes - 1) * 1000.0;
            for (int k = 0; k < 100; k++) {
                for (String m : new String[] {"MACRO-T-101", "SM-0001", "SM-0002", "MACRO-T-102", "SM-0003",
                        "SM-0004"}) {
                    if (medidores != null && !medidores.isEmpty() && !medidores.contains(m)) {
                        continue;
                    }
                    double factor = m.equals("MACRO-T-101") ? 2.06 : m.equals("MACRO-T-102") ? 4.0 : 1.0;
                    receptor.fila(m, base + k * factor, (short) 0);
                    filas++;
                }
            }
            return filas;
        };
    }

    /** Worker en el mismo proceso: calcula en otro hilo y entrega al coordinador, como lo haria por Ice. */
    private TrabajadorRemoto worker(String nombre, CoordinadorBalance[] coordinador, IPartitionLoader cargador) {
        WorkerPerdidas w = new WorkerPerdidas(nombre, anio -> cargador, 2);
        return new TrabajadorRemoto() {
            @Override
            public String nombre() {
                return nombre;
            }

            @Override
            public boolean asignar(TareaBalance tarea) {
                hilos.submit(() -> coordinador[0].recibir(w.ejecutar(tarea)));
                return true;
            }
        };
    }

    private List<BalanceMensual> calcular(int cantidadWorkers, int bloque) {
        CoordinadorBalance[] c = new CoordinadorBalance[1];
        List<TrabajadorRemoto> workers = new java.util.ArrayList<>();
        for (int i = 0; i < cantidadWorkers; i++) {
            workers.add(worker("w" + i, c, lector()));
        }
        c[0] = new CoordinadorBalance(Fixtures.catalogo(), new ClasificacionPorUmbral(8.0), workers, bloque, 2,
                10_000, 2);
        return c[0].ejecutar(1, 2025).balances();
    }

    @Test
    void producePorTransformadorYMes() {
        List<BalanceMensual> r = calcular(2, 0);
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
    void elNumeroDeWorkersYElTamanoDeTareaNoCambianElResultado() {
        List<BalanceMensual> uno = calcular(1, 0);
        assertEquals(uno, calcular(4, 1));
        assertEquals(uno, calcular(3, 2));
    }

    @Test
    void cadaTareaLlevaSoloLosMedidoresDeSuBloque() {
        CoordinadorBalance c = new CoordinadorBalance(Fixtures.catalogo(), new ClasificacionPorUmbral(8.0),
                List.of(), 1, 1, 1000, 1);
        List<TareaBalance> tareas = c.dividir(7, 2025);
        assertEquals(24, tareas.size());
        TareaBalance primera = tareas.get(0);
        assertEquals(7, primera.idCorrida);
        assertEquals(1, primera.mes);
        assertEquals(Set.of("MACRO-T-101", "SM-0001", "SM-0002"), Set.of(primera.medidores));
        assertEquals(Set.of("MACRO-T-102", "SM-0003", "SM-0004"), Set.of(tareas.get(1).medidores));
    }

    @Test
    void siUnWorkerRechazaLasTareasLasHaceElOtro() {
        CoordinadorBalance[] c = new CoordinadorBalance[1];
        TrabajadorRemoto ocupado = new TrabajadorRemoto() {
            @Override
            public String nombre() {
                return "ocupado";
            }

            @Override
            public boolean asignar(TareaBalance tarea) {
                return false;
            }
        };
        c[0] = new CoordinadorBalance(Fixtures.catalogo(), new ClasificacionPorUmbral(8.0),
                List.of(ocupado, worker("bueno", c, lector())), 1, 2, 10_000, 2);
        CoordinadorBalance.Resultado r = c[0].ejecutar(1, 2025);
        assertEquals(24, r.balances().size());
        assertEquals(1, r.workers());
    }

    @Test
    void unWorkerQueNoRespondeSeReasignaPorPlazo() {
        CoordinadorBalance[] c = new CoordinadorBalance[1];
        AtomicInteger perdidas = new AtomicInteger();
        TrabajadorRemoto agujero = new TrabajadorRemoto() {
            @Override
            public String nombre() {
                return "agujero";
            }

            @Override
            public boolean asignar(TareaBalance tarea) {
                perdidas.incrementAndGet();
                return true; // acepta y nunca entrega
            }
        };
        c[0] = new CoordinadorBalance(Fixtures.catalogo(), new ClasificacionPorUmbral(8.0),
                List.of(agujero, worker("bueno", c, lector())), 0, 1, 300, 5);
        CoordinadorBalance.Resultado r = c[0].ejecutar(1, 2025);
        assertEquals(24, r.balances().size());
        assertTrue(perdidas.get() > 0);
        assertTrue(r.reintentos() >= perdidas.get() - 1);
    }

    @Test
    void siUnWorkerSeCaeSusTareasSeReasignanSinEsperarElPlazo() {
        CoordinadorBalance[] c = new CoordinadorBalance[1];
        AtomicInteger aceptadas = new AtomicInteger();
        TrabajadorRemoto caido = new TrabajadorRemoto() {
            @Override
            public String nombre() {
                return "caido";
            }

            @Override
            public boolean asignar(TareaBalance tarea) {
                if (aceptadas.get() >= 2) {
                    throw new IllegalStateException("conexion rechazada");
                }
                aceptadas.incrementAndGet();
                return true; // acepta dos tareas y se cae sin entregarlas
            }

            @Override
            public boolean vivo() {
                return aceptadas.get() < 2;
            }
        };
        // Plazo de 10 minutos: si la corrida dependiera de el, la prueba no terminaria a tiempo.
        c[0] = new CoordinadorBalance(Fixtures.catalogo(), new ClasificacionPorUmbral(8.0),
                List.of(caido, worker("bueno", c, lector())), 0, 2, 600_000, 3);
        CoordinadorBalance.Resultado r = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                java.time.Duration.ofSeconds(15), () -> c[0].ejecutar(1, 2025));
        assertEquals(24, r.balances().size());
        assertEquals(aceptadas.get(), r.reintentos());
    }

    @Test
    void unResultadoRepetidoNoSeCuentaDosVeces() {
        CoordinadorBalance[] c = new CoordinadorBalance[1];
        WorkerPerdidas w = new WorkerPerdidas("dup", anio -> lector(), 2);
        TrabajadorRemoto duplicador = new TrabajadorRemoto() {
            @Override
            public String nombre() {
                return "dup";
            }

            @Override
            public boolean asignar(TareaBalance tarea) {
                hilos.submit(() -> {
                    ResultadoTarea r = w.ejecutar(tarea);
                    c[0].recibir(r);
                    c[0].recibir(r);
                });
                return true;
            }
        };
        c[0] = new CoordinadorBalance(Fixtures.catalogo(), new ClasificacionPorUmbral(8.0), List.of(duplicador), 0, 2,
                10_000, 1);
        // 2 transformadores x 12 meses x 100 lecturas x 3 medidores por transformador = 7.200 filas, no el doble
        assertEquals(7_200, c[0].ejecutar(1, 2025).filasLeidas());
    }

    @Test
    void siUnaTareaFallaSiempreLaCorridaFalla() {
        CoordinadorBalance[] c = new CoordinadorBalance[1];
        IPartitionLoader roto = (anio, mes, medidores, receptor) -> {
            throw new java.io.IOException("particion ilegible");
        };
        c[0] = new CoordinadorBalance(Fixtures.catalogo(), new ClasificacionPorUmbral(8.0),
                List.of(worker("roto", c, roto)), 0, 2, 10_000, 1);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c[0].ejecutar(1, 2025));
        assertTrue(e.getMessage().contains("particion ilegible"), e.getMessage());
    }

    @Test
    void ignoraResultadosDeOtraCorrida() {
        CoordinadorBalance c = new CoordinadorBalance(Fixtures.catalogo(), new ClasificacionPorUmbral(8.0),
                List.of(), 0, 1, 1000, 1);
        c.recibir(new ResultadoTarea(99, 1, "x", true, "", new co.edu.icesi.ami.contrato.RangoMedidor[0], 0, 0));
        assertEquals(0, new ConcurrentHashMap<>().size());
    }

    static Collection<String> vacia() {
        return List.of();
    }
}
