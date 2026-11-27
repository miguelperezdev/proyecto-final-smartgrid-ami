package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.BalanceEnCurso;
import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.ILossAnalytics;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;
import co.edu.icesi.ami.contrato.ResumenCorrida;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.dominio.BalanceCircuito;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Componente MotorPerdidas del nodo 4 (ILossAnalytics): calcula el balance mensual y el porcentaje de perdidas
 * con Fork/Join, clasifica los transformadores y circuitos criticos y guarda el resultado en RepositorioAMI.
 * Es el sujeto real del Proxy: el API Gateway le consulta los indicadores a traves de ControladorWeb.
 */
public final class MotorPerdidas implements ILossAnalytics {

    private final CatalogoTopologia catalogo;
    private final java.util.function.IntFunction<IDataReader> lectores;
    private final ITimeSeriesStorePrx almacen;
    private final EstrategiaClasificacion estrategia;
    private final int paralelismo;
    private final int transformadoresPorTarea;
    private final ExecutorService ejecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "motor-perdidas");
        t.setDaemon(true);
        return t;
    });
    private final AtomicReference<ResumenCorrida> actual = new AtomicReference<>();

    public MotorPerdidas(CatalogoTopologia catalogo, java.util.function.IntFunction<IDataReader> lectores,
            ITimeSeriesStorePrx almacen,
            EstrategiaClasificacion estrategia, int paralelismo, int transformadoresPorTarea) {
        this.catalogo = catalogo;
        this.lectores = lectores;
        this.almacen = almacen;
        this.estrategia = estrategia;
        this.paralelismo = paralelismo;
        this.transformadoresPorTarea = transformadoresPorTarea;
    }

    /** Calcula el balance del anio, lo guarda y devuelve el resumen. Bloquea hasta terminar. */
    public ResumenCorrida ejecutar(int anio) {
        long id = almacen.crearCorrida("distribuida", estrategia.nombre(), estrategia.umbralPct(), anio);
        return ejecutarCorrida(id, anio);
    }

    private ResumenCorrida ejecutarCorrida(long id, int anio) {
        ResumenCorrida enCurso = resumen(id, "EN_CURSO", anio, 0, 0, 0, 0, 0, "");
        actual.set(enCurso);
        try {
            long inicioFuente = System.nanoTime();
            IDataReader lector = lectores.apply(anio);
            long aperturaMs = (System.nanoTime() - inicioFuente) / 1_000_000L;
            ultimaFuente = lector instanceof AlmacenColumnar ? "columnar" : "postgres";
            CalculadorBalanceForkJoin calculador = new CalculadorBalanceForkJoin(lector, catalogo, estrategia,
                    paralelismo, transformadoresPorTarea);
            // La duracion incluye abrir la fuente (comprobar la version y, si hace falta, mapear y precargar).
            CalculadorBalanceForkJoin.Resultado r = calculador.ejecutar(anio).sumando(aperturaMs);

            List<FilaBalance> filas = new ArrayList<>();
            r.balances().forEach(b -> filas.add(Convertidores.aFila(b)));
            r.circuitos().forEach(b -> filas.add(Convertidores.aFila(b)));
            almacen.guardarBalance(id, filas.toArray(new FilaBalance[0]));
            almacen.finalizarCorrida(id, r.filasLeidas(), r.duracionMs());

            int criticosT = (int) r.balances().stream().filter(b -> b.clasificacion() == Clasificacion.CRITICO).count();
            int criticosC = (int) r.circuitos().stream().filter(b -> b.clasificacion() == Clasificacion.CRITICO)
                    .count();
            ResumenCorrida fin = resumen(id, "TERMINADA", anio, r.filasLeidas(), r.duracionMs(), r.paralelismo(),
                    criticosT, criticosC, "");
            actual.set(fin);
            ultimoResultado = r;
            Log.info("Corrida %d: %,d filas en %,d ms (%,.0f filas/s) con paralelismo %d, fuente %s | criticos: %d "
                    + "transformador-mes, %d circuito-mes", id, r.filasLeidas(), r.duracionMs(),
                    r.filasLeidas() * 1000.0 / Math.max(1, r.duracionMs()), r.paralelismo(), ultimaFuente,
                    criticosT, criticosC);
            return fin;
        } catch (RuntimeException e) {
            Log.error("Corrida %d fallida: %s", id, e.getMessage());
            ResumenCorrida error = resumen(id, "FALLIDA", anio, 0, 0, paralelismo, 0, 0, String.valueOf(e.getMessage()));
            actual.set(error);
            throw e;
        }
    }

    private volatile CalculadorBalanceForkJoin.Resultado ultimoResultado;
    private volatile String ultimaFuente = "";

    /** "columnar" o "postgres": de donde leyo la ultima corrida. */
    public String ultimaFuente() {
        return ultimaFuente;
    }

    /** Resultado de la ultima corrida terminada en este proceso (para imprimir el detalle desde la linea de comandos). */
    public CalculadorBalanceForkJoin.Resultado ultimoResultado() {
        return ultimoResultado;
    }

    public List<BalanceMensual> criticos(CalculadorBalanceForkJoin.Resultado r) {
        return r.balances().stream().filter(b -> b.clasificacion() == Clasificacion.CRITICO).toList();
    }

    public List<BalanceCircuito> circuitosCriticos(CalculadorBalanceForkJoin.Resultado r) {
        return r.circuitos().stream().filter(b -> b.clasificacion() == Clasificacion.CRITICO).toList();
    }

    private ResumenCorrida resumen(long id, String estado, int anio, long filas, long duracion, int par, int ct, int cc,
            String detalle) {
        return new ResumenCorrida(id, "distribuida", estado, estrategia.nombre(), estrategia.umbralPct(), anio, filas,
                duracion, par, ct, cc, detalle);
    }

    // ------------------------------------------------------------------ ILossAnalytics

    @Override
    public synchronized long iniciarBalance(int anio, Current current) throws BalanceEnCurso {
        ResumenCorrida c = actual.get();
        if (c != null && "EN_CURSO".equals(c.estado)) {
            throw new BalanceEnCurso(c.idCorrida);
        }
        long id = almacen.crearCorrida("distribuida", estrategia.nombre(), estrategia.umbralPct(), anio);
        actual.set(resumen(id, "EN_CURSO", anio, 0, 0, paralelismo, 0, 0, ""));
        ejecutor.submit(() -> {
            try {
                ejecutarCorrida(id, anio);
            } catch (RuntimeException e) {
                // ya registrado en ejecutarCorrida
            }
        });
        return id;
    }

    @Override
    public ResumenCorrida estadoBalance(Current current) {
        ResumenCorrida c = actual.get();
        return c != null ? c : almacen.ultimaCorrida();
    }

    @Override
    public FilaBalance[] consultarBalance(int anio, int mes, Current current) {
        return almacen.consultarBalance(anio, mes);
    }

    public void cerrar() {
        ejecutor.shutdownNow();
    }
}
