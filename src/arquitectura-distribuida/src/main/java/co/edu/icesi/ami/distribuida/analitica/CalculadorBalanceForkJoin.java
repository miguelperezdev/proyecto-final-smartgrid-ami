package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.distribuida.dominio.BalanceCircuito;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import co.edu.icesi.ami.distribuida.dominio.Transformador;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.Log;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveAction;
import java.util.concurrent.RecursiveTask;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Componente CalculadorBalanceEnergetico (patron Fork/Join) del MotorPerdidas.
 *
 * <ul>
 * <li><b>Fork:</b> el anio se divide en unidades de trabajo (mes, bloque de transformadores). Una tarea recursiva
 *     parte la lista de unidades por la mitad hasta quedar con una sola.</li>
 * <li><b>Calculo:</b> cada tarea hoja lee su particion mensual y calcula min y max de energia por medidor con su
 *     propio acumulador. Las tareas no comparten estado ni se coordinan entre si.</li>
 * <li><b>Join:</b> se unen los resultados parciales; despues se agrega por circuito y se clasifica.</li>
 * </ul>
 * La energia mensual de un medidor es MAX - MIN de su acumulado, igual que en el monolito: por eso los dos
 * producen el mismo balance y la unica diferencia medible es el paralelismo.
 */
public final class CalculadorBalanceForkJoin {

    public record Resultado(List<BalanceMensual> balances, List<BalanceCircuito> circuitos, long filasLeidas,
            long duracionMs, int paralelismo, int unidades) {

        Resultado sumando(long ms) {
            return new Resultado(balances, circuitos, filasLeidas, duracionMs + ms, paralelismo, unidades);
        }
    }

    private record Unidad(int mes, List<String> transformadores) {
    }

    private record Parcial(List<BalanceMensual> balances, long filas) {
        Parcial unir(Parcial otro) {
            List<BalanceMensual> todos = new ArrayList<>(balances.size() + otro.balances.size());
            todos.addAll(balances);
            todos.addAll(otro.balances);
            return new Parcial(todos, filas + otro.filas);
        }
    }

    private final IDataReader lector;
    private final CatalogoTopologia catalogo;
    private final EstrategiaClasificacion estrategia;
    private final int paralelismo;
    private final int transformadoresPorTarea;

    /** paralelismo 0 = una hebra por nucleo disponible. transformadoresPorTarea 0 = todos en una tarea por mes. */
    public CalculadorBalanceForkJoin(IDataReader lector, CatalogoTopologia catalogo,
            EstrategiaClasificacion estrategia, int paralelismo, int transformadoresPorTarea) {
        this.lector = lector;
        this.catalogo = catalogo;
        this.estrategia = estrategia;
        this.paralelismo = paralelismo > 0 ? paralelismo : Runtime.getRuntime().availableProcessors();
        this.transformadoresPorTarea = transformadoresPorTarea;
    }

    public Resultado ejecutar(int anio) {
        if (lector instanceof FuenteSegmentos fuente) {
            return ejecutarPorSegmentos(fuente, anio);
        }
        long t0 = System.nanoTime();
        List<Unidad> unidades = dividir();
        Log.info("Fork/Join: %d unidades de trabajo (12 meses x %d bloques de transformadores), paralelismo %d",
                unidades.size(), unidades.size() / 12, paralelismo);
        AtomicInteger terminadas = new AtomicInteger();
        ForkJoinPool pool = new ForkJoinPool(paralelismo);
        Parcial total;
        try {
            total = pool.invoke(new Tarea(anio, unidades, 0, unidades.size(), terminadas));
        } finally {
            pool.shutdown();
        }
        List<BalanceMensual> balances = new ArrayList<>(total.balances());
        balances.sort(Comparator.comparingInt(BalanceMensual::anio).thenComparingInt(BalanceMensual::mes)
                .thenComparing(BalanceMensual::transformerId));
        List<BalanceCircuito> circuitos = AcumuladorBalance.agregarPorCircuito(balances, estrategia.umbralPct());
        long duracionMs = (System.nanoTime() - t0) / 1_000_000L;
        return new Resultado(balances, circuitos, total.filas(), duracionMs, paralelismo, unidades.size());
    }

    /**
     * Fork/Join de grano fino: una tarea hoja por (mes, medidor). Los segmentos son independientes y el robo de
     * trabajo reparte la carga. El join concatena los rangos; la formula del balance es la misma de siempre.
     */
    private Resultado ejecutarPorSegmentos(FuenteSegmentos fuente, int anio) {
        long t0 = System.nanoTime();
        List<FuenteSegmentos.Segmento> segmentos = fuente.segmentos(anio);
        FuenteSegmentos.Rango[] rangos = new FuenteSegmentos.Rango[segmentos.size()];
        ForkJoinPool pool = new ForkJoinPool(paralelismo);
        try {
            if (!segmentos.isEmpty()) {
                pool.invoke(new TareaSegmentos(segmentos, rangos, 0, segmentos.size()));
            }
        } finally {
            pool.shutdown();
        }
        AcumuladorBalance acumulador = new AcumuladorBalance(catalogo);
        for (FuenteSegmentos.Rango r : rangos) {
            acumulador.registrarRango(anio, r);
        }
        List<BalanceMensual> balances = acumulador.balancesPorTransformador(estrategia);
        List<BalanceCircuito> circuitos = AcumuladorBalance.agregarPorCircuito(balances, estrategia.umbralPct());
        long duracionMs = (System.nanoTime() - t0) / 1_000_000L;
        Log.info("Fork/Join: %d segmentos (mes, medidor), paralelismo %d", segmentos.size(), paralelismo);
        return new Resultado(balances, circuitos, acumulador.filas(), duracionMs, paralelismo, segmentos.size());
    }

    /** Cada hoja escribe solo su posicion de {@code rangos}; el join hace visibles las escrituras. */
    private static final class TareaSegmentos extends RecursiveAction {
        private static final long serialVersionUID = 1L;
        private final transient List<FuenteSegmentos.Segmento> segmentos;
        private final transient FuenteSegmentos.Rango[] rangos;
        private final int desde;
        private final int hasta;

        TareaSegmentos(List<FuenteSegmentos.Segmento> segmentos, FuenteSegmentos.Rango[] rangos, int desde,
                int hasta) {
            this.segmentos = segmentos;
            this.rangos = rangos;
            this.desde = desde;
            this.hasta = hasta;
        }

        @Override
        protected void compute() {
            if (hasta - desde == 1) {
                rangos[desde] = segmentos.get(desde).calcular();
                return;
            }
            int medio = (desde + hasta) >>> 1;
            invokeAll(new TareaSegmentos(segmentos, rangos, desde, medio),
                    new TareaSegmentos(segmentos, rangos, medio, hasta));
        }
    }

    /** Doce meses por bloques de transformadores ordenados por id. */
    private List<Unidad> dividir() {
        List<String> ids = catalogo.transformadores().stream().map(Transformador::transformerId).sorted().toList();
        int bloque = transformadoresPorTarea <= 0 ? Math.max(1, ids.size()) : transformadoresPorTarea;
        List<Unidad> unidades = new ArrayList<>();
        for (int mes = 1; mes <= 12; mes++) {
            for (int i = 0; i < ids.size(); i += bloque) {
                unidades.add(new Unidad(mes, ids.subList(i, Math.min(ids.size(), i + bloque))));
            }
        }
        return unidades;
    }

    private final class Tarea extends RecursiveTask<Parcial> {
        private static final long serialVersionUID = 1L;
        private final int anio;
        private final transient List<Unidad> unidades;
        private final int desde;
        private final int hasta;
        private final transient AtomicInteger terminadas;

        Tarea(int anio, List<Unidad> unidades, int desde, int hasta, AtomicInteger terminadas) {
            this.anio = anio;
            this.unidades = unidades;
            this.desde = desde;
            this.hasta = hasta;
            this.terminadas = terminadas;
        }

        @Override
        protected Parcial compute() {
            if (hasta - desde == 1) {
                return hoja(unidades.get(desde));
            }
            int medio = (desde + hasta) >>> 1;
            Tarea izquierda = new Tarea(anio, unidades, desde, medio, terminadas);
            Tarea derecha = new Tarea(anio, unidades, medio, hasta, terminadas);
            derecha.fork();
            Parcial a = izquierda.compute();
            Parcial b = derecha.join();
            return a.unir(b);
        }

        private Parcial hoja(Unidad u) {
            AcumuladorBalance acumulador = new AcumuladorBalance(catalogo);
            try {
                lector.leerMes(anio, u.mes(), u.transformadores(), (meter, energia, codigo) ->
                        acumulador.registrar(meter, anio, u.mes(), energia, CodigoEvento.desdeCodigo(codigo)));
            } catch (SQLException e) {
                throw new IllegalStateException("Fallo al leer " + anio + "-" + u.mes() + ": " + e.getMessage(), e);
            }
            Set<String> propios = Set.copyOf(u.transformadores());
            List<BalanceMensual> balances = acumulador.balancesPorTransformador(estrategia).stream()
                    .filter(b -> propios.contains(b.transformerId())).toList();
            Log.info("  unidad %d/%d lista: mes %02d, %d transformadores, %,d filas", terminadas.incrementAndGet(),
                    unidades.size(), u.mes(), propios.size(), acumulador.filas());
            return new Parcial(balances, acumulador.filas());
        }
    }
}
