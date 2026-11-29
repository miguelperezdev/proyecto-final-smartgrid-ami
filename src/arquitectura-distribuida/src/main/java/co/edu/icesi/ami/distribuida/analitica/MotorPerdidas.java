package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.BalanceEnCurso;
import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.ILossAnalytics;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;
import co.edu.icesi.ami.contrato.ResumenCorrida;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Componente MotorPerdidas del nodo 4 (patron Master/Worker, rol Master). Ofrece ILossAnalytics, reparte el balance
 * anual entre los WorkerPerdidas del nodo 6 con el {@link CoordinadorBalance}, clasifica los transformadores y
 * circuitos criticos y guarda el resultado en RepositorioAMI (ITimeSeriesStore). Es tambien el sujeto real del Proxy:
 * el API Gateway le consulta los indicadores a traves de ControladorWeb.
 *
 * Su IResultCollector lo implementa {@link ColectorResultados}, que se registra junto a este servant (un servant de
 * Ice no puede implementar dos interfaces Slice).
 */
public final class MotorPerdidas implements ILossAnalytics {

    private final CoordinadorBalance coordinador;
    private final ITimeSeriesStorePrx almacen;
    private final EstrategiaClasificacion estrategia;
    private final ExecutorService ejecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "motor-perdidas");
        t.setDaemon(true);
        return t;
    });
    private final AtomicReference<ResumenCorrida> actual = new AtomicReference<>();

    public MotorPerdidas(CoordinadorBalance coordinador, ITimeSeriesStorePrx almacen,
            EstrategiaClasificacion estrategia) {
        this.coordinador = coordinador;
        this.almacen = almacen;
        this.estrategia = estrategia;
    }

    /** Calcula el balance del anio, lo guarda y devuelve el resumen. Bloquea hasta terminar. */
    public ResumenCorrida ejecutar(int anio) {
        long id = almacen.crearCorrida("distribuida", estrategia.nombre(), estrategia.umbralPct(), anio);
        return ejecutarCorrida(id, anio);
    }

    private ResumenCorrida ejecutarCorrida(long id, int anio) {
        actual.set(resumen(id, "EN_CURSO", anio, 0, 0, coordinador.cantidadWorkers(), 0, 0, ""));
        try {
            CoordinadorBalance.Resultado r = coordinador.ejecutar(id, anio);

            List<FilaBalance> filas = new ArrayList<>();
            r.balances().forEach(b -> filas.add(Convertidores.aFila(b)));
            r.circuitos().forEach(b -> filas.add(Convertidores.aFila(b)));
            almacen.guardarBalance(id, filas.toArray(new FilaBalance[0]));
            almacen.finalizarCorrida(id, r.filasLeidas(), r.duracionMs());

            int criticosT = (int) r.balances().stream().filter(b -> b.clasificacion() == Clasificacion.CRITICO).count();
            int criticosC = (int) r.circuitos().stream().filter(b -> b.clasificacion() == Clasificacion.CRITICO)
                    .count();
            ResumenCorrida fin = resumen(id, "TERMINADA", anio, r.filasLeidas(), r.duracionMs(), r.workers(),
                    criticosT, criticosC, String.format("workers=%d tareas=%d reasignaciones=%d", r.workers(),
                            r.tareas(), r.reintentos()));
            actual.set(fin);
            Log.info("Corrida %d: %,d filas en %,d ms (%,.0f filas/s) con %d Workers y %d tareas | criticos: %d "
                    + "transformador-mes, %d circuito-mes", id, r.filasLeidas(), r.duracionMs(),
                    r.filasLeidas() * 1000.0 / Math.max(1, r.duracionMs()), r.workers(), r.tareas(), criticosT,
                    criticosC);
            return fin;
        } catch (RuntimeException e) {
            Log.error("Corrida %d fallida: %s", id, e.getMessage());
            actual.set(resumen(id, "FALLIDA", anio, 0, 0, coordinador.cantidadWorkers(), 0, 0,
                    String.valueOf(e.getMessage())));
            throw e;
        }
    }

    private ResumenCorrida resumen(long id, String estado, int anio, long filas, long duracion, int workers, int ct,
            int cc, String detalle) {
        return new ResumenCorrida(id, "distribuida", estado, estrategia.nombre(), estrategia.umbralPct(), anio, filas,
                duracion, workers, ct, cc, detalle);
    }

    // ------------------------------------------------------------------ ILossAnalytics

    @Override
    public synchronized long iniciarBalance(int anio, Current current) throws BalanceEnCurso {
        ResumenCorrida c = actual.get();
        if (c != null && "EN_CURSO".equals(c.estado)) {
            throw new BalanceEnCurso(c.idCorrida);
        }
        long id = almacen.crearCorrida("distribuida", estrategia.nombre(), estrategia.umbralPct(), anio);
        actual.set(resumen(id, "EN_CURSO", anio, 0, 0, coordinador.cantidadWorkers(), 0, 0, ""));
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
