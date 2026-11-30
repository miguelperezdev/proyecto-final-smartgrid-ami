package co.edu.icesi.ami.distribuida.worker;

import co.edu.icesi.ami.contrato.IResultCollectorPrx;
import co.edu.icesi.ami.contrato.ITaskAssign;
import co.edu.icesi.ami.contrato.RangoMedidor;
import co.edu.icesi.ami.contrato.ResultadoTarea;
import co.edu.icesi.ami.contrato.TareaBalance;
import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import com.zeroc.Ice.LocalException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

/**
 * Componente WorkerPerdidas del nodo 6 (patron Master/Worker, rol Worker). Ofrece ITaskAssign al Master, que le
 * asigna tareas (un mes de un bloque de transformadores); lee la particion con IPartitionLoader (LectorDataSet),
 * calcula el minimo y el maximo de energia de cada medidor y entrega el resultado al IResultCollector del Master.
 *
 * No coordina con otros Workers ni conoce la topologia: todo lo que necesita viaja en la tarea. Por eso se pueden
 * levantar tantos Workers como se quiera, en una o en varias PC, sin cambiar el Master.
 */
public final class WorkerPerdidas implements ITaskAssign {

    private static final int INTENTOS_ENTREGA = 3;

    private final String nombre;
    private final IntFunction<IPartitionLoader> fuente;
    private final int hilos;
    private final ExecutorService ejecutor;
    private final AtomicInteger ocupados = new AtomicInteger();
    private final AtomicInteger terminadas = new AtomicInteger();

    /** {@code fuente} entrega el cargador del anio de cada tarea (copia columnar local o IDataReader del nodo 3). */
    public WorkerPerdidas(String nombre, IntFunction<IPartitionLoader> fuente, int hilos) {
        this.nombre = nombre;
        this.fuente = fuente;
        this.hilos = Math.max(1, hilos);
        this.ejecutor = Executors.newFixedThreadPool(this.hilos, r -> {
            Thread t = new Thread(r, "worker-perdidas");
            t.setDaemon(true);
            return t;
        });
    }

    public String nombre() {
        return nombre;
    }

    public int terminadas() {
        return terminadas.get();
    }

    // ------------------------------------------------------------------ ITaskAssign

    @Override
    public boolean asignar(TareaBalance tarea, IResultCollectorPrx colector, Current current) {
        if (ocupados.incrementAndGet() > hilos) {
            ocupados.decrementAndGet();
            return false; // todos los hilos ocupados: el Master la ofrece a otro Worker o espera
        }
        ejecutor.submit(() -> {
            try {
                entregar(colector, ejecutar(tarea));
            } finally {
                ocupados.decrementAndGet();
            }
        });
        return true;
    }

    private void entregar(IResultCollectorPrx colector, ResultadoTarea resultado) {
        for (int intento = 1; intento <= INTENTOS_ENTREGA; intento++) {
            try {
                colector.entregar(resultado);
                terminadas.incrementAndGet();
                return;
            } catch (LocalException e) {
                Log.error("%s: no se pudo entregar la tarea %d (intento %d de %d): %s", nombre, resultado.numero,
                        intento, INTENTOS_ENTREGA, e);
                try {
                    Thread.sleep(1000L * intento);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        Log.error("%s: tarea %d sin entregar; el Master la reasignara al vencer su plazo", nombre, resultado.numero);
    }

    // ------------------------------------------------------------------ calculo

    /** Calcula una tarea. Nunca lanza: un fallo se informa al Master en el resultado para que la reasigne. */
    public ResultadoTarea ejecutar(TareaBalance tarea) {
        long inicio = System.nanoTime();
        try {
            IPartitionLoader cargador = fuente.apply(tarea.anio);
            Set<String> medidores = new HashSet<>(List.of(tarea.medidores));
            List<RangoMedidor> rangos;
            long filas;
            if (cargador instanceof IPartitionLoader.CalculaRangos directo) {
                rangos = directo.rangos(tarea.anio, tarea.mes, medidores);
                filas = rangos.stream().mapToLong(r -> r.filas).sum();
            } else {
                Map<String, double[]> acumulado = new LinkedHashMap<>();
                byte tamper = (byte) CodigoEvento.TAMPER.codigo();
                filas = cargador.leerParticion(tarea.anio, tarea.mes, medidores, (medidor, energia, codigo) -> {
                    double[] a = acumulado.computeIfAbsent(medidor,
                            k -> new double[] {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0, 0});
                    if (energia < a[0]) {
                        a[0] = energia;
                    }
                    if (energia > a[1]) {
                        a[1] = energia;
                    }
                    a[2]++;
                    if (codigo == tamper) {
                        a[3]++;
                    }
                });
                rangos = new ArrayList<>(acumulado.size());
                acumulado.forEach((medidor, a) -> rangos.add(
                        new RangoMedidor(medidor, tarea.mes, a[0], a[1], (long) a[2], (int) a[3])));
            }
            long ms = (System.nanoTime() - inicio) / 1_000_000L;
            Log.info("%s: tarea %d lista (mes %02d, %d medidores, %,d filas, %,d ms)", nombre, tarea.numero,
                    tarea.mes, rangos.size(), filas, ms);
            return new ResultadoTarea(tarea.idCorrida, tarea.numero, nombre, true, "",
                    rangos.toArray(new RangoMedidor[0]), filas, ms);
        } catch (Exception e) {
            long ms = (System.nanoTime() - inicio) / 1_000_000L;
            Log.error("%s: tarea %d fallo: %s", nombre, tarea.numero, e.getMessage());
            return new ResultadoTarea(tarea.idCorrida, tarea.numero, nombre, false, String.valueOf(e.getMessage()),
                    new RangoMedidor[0], 0, ms);
        }
    }

    public void cerrar() {
        ejecutor.shutdownNow();
    }
}
