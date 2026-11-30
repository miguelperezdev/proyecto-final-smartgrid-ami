package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.RangoMedidor;
import co.edu.icesi.ami.contrato.ResultadoTarea;
import co.edu.icesi.ami.contrato.TareaBalance;
import co.edu.icesi.ami.distribuida.dominio.BalanceCircuito;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.dominio.Transformador;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.Log;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Nucleo Master del MotorPerdidas (patron Master/Worker). Divide el anio en tareas (un mes de un bloque de
 * transformadores), las reparte a los Workers por ITaskAssign, recibe los resultados por IResultCollector y, cuando
 * estan todos, agrega por transformador y por circuito y clasifica.
 *
 * <ul>
 * <li><b>Reparto dinamico:</b> cada Worker tiene un despachador que le ofrece la siguiente tarea de la cola cuando
 *     tiene cupo; el Worker mas rapido hace mas tareas.</li>
 * <li><b>Caida de un Worker:</b> mientras un Worker tiene el cupo lleno se comprueba su conexion; si no se puede
 *     conectar, sus tareas en curso vuelven a la cola sin esperar el plazo.</li>
 * <li><b>Tolerancia a fallos:</b> una tarea sin resultado al vencer su plazo, o rechazada o fallida, vuelve a la cola
 *     (hasta {@code maxReintentos}) y la toma cualquier Worker.</li>
 * <li><b>Idempotencia:</b> el resultado de una tarea cuenta una sola vez aunque llegue repetido.</li>
 * </ul>
 * La energia mensual de un medidor es MAX - MIN de su acumulado, igual que en el monolito: por eso los dos producen el
 * mismo balance y la unica diferencia medible es la arquitectura.
 */
public final class CoordinadorBalance {

    /** Sin que ningun Worker acepte ni entregue nada durante este tiempo, la corrida se da por fallida. */
    private static final long ESPERA_SIN_PROGRESO_MS = 30_000L;
    /** Cada cuanto se comprueba la conexion con un Worker que tiene todo su cupo ocupado. */
    private static final long INTERVALO_SONDEO_NS = 1_000_000_000L;

    public record Resultado(List<BalanceMensual> balances, List<BalanceCircuito> circuitos, long filasLeidas,
            long duracionMs, int workers, int tareas, int reintentos) {
    }

    /** Una corrida en curso. */
    private static final class Corrida {
        final long id;
        final int anio;
        final List<TareaBalance> tareas;
        final LinkedBlockingDeque<TareaBalance> pendientes;
        final Map<Integer, ResultadoTarea> resultados = new ConcurrentHashMap<>();
        final Map<Integer, Vuelo> enVuelo = new ConcurrentHashMap<>();
        final int[] intentos;
        final AtomicInteger reintentos = new AtomicInteger();
        final Set<String> workersQueTrabajaron = ConcurrentHashMap.newKeySet();
        volatile boolean terminada;
        volatile String fallo;
        volatile long ultimoProgresoNs = System.nanoTime();

        Corrida(long id, int anio, List<TareaBalance> tareas) {
            this.id = id;
            this.anio = anio;
            this.tareas = tareas;
            this.pendientes = new LinkedBlockingDeque<>(tareas);
            this.intentos = new int[tareas.size() + 1];
        }
    }

    private record Vuelo(TareaBalance tarea, Despachador worker, long vence) {
    }

    /** Hilo que ofrece tareas a un Worker mientras tenga cupo. */
    private final class Despachador implements Runnable {
        final TrabajadorRemoto worker;
        final Semaphore cupo;
        final Corrida corrida;
        int fallosSeguidos;
        private long ultimoSondeoNs = System.nanoTime();

        Despachador(TrabajadorRemoto worker, Corrida corrida) {
            this.worker = worker;
            this.cupo = new Semaphore(tareasPorWorker);
            this.corrida = corrida;
        }

        @Override
        public void run() {
            try {
                while (!corrida.terminada) {
                    if (!cupo.tryAcquire(100, TimeUnit.MILLISECONDS)) {
                        comprobarCaida();
                        continue;
                    }
                    TareaBalance tarea = corrida.pendientes.poll(100, TimeUnit.MILLISECONDS);
                    if (tarea == null) {
                        cupo.release();
                        continue;
                    }
                    if (corrida.resultados.containsKey(tarea.numero)) {
                        cupo.release();
                        continue; // ya tiene resultado (llego mientras esperaba en la cola)
                    }
                    ofrecer(tarea);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        /** Con el cupo lleno no hay llamadas al Worker, asi que su caida solo se ve preguntando. */
        private void comprobarCaida() {
            long ahora = System.nanoTime();
            if (ahora - ultimoSondeoNs < INTERVALO_SONDEO_NS) {
                return;
            }
            ultimoSondeoNs = ahora;
            if (worker.vivo() || corrida.terminada) {
                return;
            }
            for (Vuelo v : corrida.enVuelo.values()) {
                if (v.worker() == this && corrida.enVuelo.remove(v.tarea().numero, v)) {
                    cupo.release();
                    Log.error("Master: se perdio la conexion con %s; se reasigna la tarea %d", worker.nombre(),
                            v.tarea().numero);
                    reasignar(corrida, v.tarea(), "se perdio la conexion con el Worker");
                }
            }
        }

        private void ofrecer(TareaBalance tarea) throws InterruptedException {
            // El vuelo se registra antes de ofrecer: el resultado puede llegar antes de que asignar() retorne.
            Vuelo vuelo = new Vuelo(tarea, this, System.nanoTime() + plazoTareaMs * 1_000_000L);
            corrida.enVuelo.put(tarea.numero, vuelo);
            boolean aceptada = false;
            try {
                aceptada = worker.asignar(tarea);
                fallosSeguidos = 0;
            } catch (RuntimeException e) {
                fallosSeguidos++;
                Log.error("Master: %s no responde (%s)", worker.nombre(), e.getMessage());
            }
            if (aceptada) {
                // Los Workers que trabajaron se cuentan al recibir su resultado (con el nombre que el Worker envia):
                // contarlos tambien aqui, con el nombre del proxy, duplicaba cada Worker en el resumen.
                corrida.ultimoProgresoNs = System.nanoTime();
                return;
            }
            if (corrida.enVuelo.remove(tarea.numero, vuelo)) {
                cupo.release();
                corrida.pendientes.addFirst(tarea);
            }
            Thread.sleep(Math.min(5000L, 250L * (1L + fallosSeguidos * fallosSeguidos)));
        }
    }

    private final CatalogoTopologia catalogo;
    private final EstrategiaClasificacion estrategia;
    private final List<TrabajadorRemoto> workers;
    private final int transformadoresPorTarea;
    private final int tareasPorWorker;
    private final long plazoTareaMs;
    private final int maxReintentos;
    private volatile Corrida actual;

    /**
     * @param transformadoresPorTarea tamano del bloque de transformadores; 0 = todos en una tarea por mes
     * @param tareasPorWorker         tareas que cada Worker puede tener en vuelo (debe ser menor o igual a sus hilos)
     * @param plazoTareaMs            sin resultado en este plazo la tarea se reasigna
     * @param maxReintentos           reasignaciones permitidas por tarea antes de dar la corrida por fallida
     */
    public CoordinadorBalance(CatalogoTopologia catalogo, EstrategiaClasificacion estrategia,
            List<TrabajadorRemoto> workers, int transformadoresPorTarea, int tareasPorWorker, long plazoTareaMs,
            int maxReintentos) {
        this.catalogo = catalogo;
        this.estrategia = estrategia;
        this.workers = List.copyOf(workers);
        this.transformadoresPorTarea = transformadoresPorTarea;
        this.tareasPorWorker = Math.max(1, tareasPorWorker);
        this.plazoTareaMs = plazoTareaMs;
        this.maxReintentos = maxReintentos;
    }

    public int cantidadWorkers() {
        return workers.size();
    }

    // ------------------------------------------------------------------ Master: reparto y recoleccion

    /** Calcula el balance del anio con los Workers. Bloquea hasta terminar; solo una corrida a la vez. */
    public synchronized Resultado ejecutar(long idCorrida, int anio) {
        if (workers.isEmpty()) {
            throw new IllegalStateException("No hay Workers configurados (analitica.trabajadores)");
        }
        long t0 = System.nanoTime();
        List<TareaBalance> tareas = dividir(idCorrida, anio);
        Corrida c = new Corrida(idCorrida, anio, tareas);
        actual = c;
        Log.info("Master: %d tareas (12 meses x %d bloques de transformadores) para %d Workers", tareas.size(),
                tareas.size() / 12, workers.size());
        List<Thread> hilos = new ArrayList<>();
        for (TrabajadorRemoto w : workers) {
            Thread h = new Thread(new Despachador(w, c), "despachador-" + w.nombre());
            h.setDaemon(true);
            h.start();
            hilos.add(h);
        }
        try {
            esperar(c);
        } finally {
            c.terminada = true;
            hilos.forEach(Thread::interrupt);
            actual = null;
        }
        if (c.fallo != null) {
            throw new IllegalStateException(c.fallo);
        }
        return agregar(c, t0);
    }

    private void esperar(Corrida c) {
        while (c.resultados.size() < c.tareas.size() && c.fallo == null) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                c.fallo = "Corrida interrumpida";
                return;
            }
            long ahora = System.nanoTime();
            for (Vuelo v : c.enVuelo.values()) {
                if (ahora > v.vence() && c.enVuelo.remove(v.tarea().numero, v)) {
                    v.worker().cupo.release();
                    Log.error("Master: la tarea %d no tuvo resultado de %s en %d ms; se reasigna", v.tarea().numero,
                            v.worker().worker.nombre(), plazoTareaMs);
                    reasignar(c, v.tarea(), "sin resultado en el plazo");
                }
            }
            if (c.fallo == null && (ahora - c.ultimoProgresoNs) / 1_000_000L > ESPERA_SIN_PROGRESO_MS
                    && c.enVuelo.isEmpty()) {
                c.fallo = "Ningun Worker acepta tareas desde hace " + (ahora - c.ultimoProgresoNs) / 1_000_000_000L
                        + " s (se esperaban " + workers.size() + "): revise que los nodos 6 esten arriba";
            }
        }
    }

    private void reasignar(Corrida c, TareaBalance tarea, String motivo) {
        if (++c.intentos[tarea.numero] > maxReintentos) {
            c.fallo = "La tarea " + tarea.numero + " (mes " + tarea.mes + ") fallo " + c.intentos[tarea.numero]
                    + " veces: " + motivo;
            return;
        }
        c.reintentos.incrementAndGet();
        c.pendientes.addFirst(tarea);
    }

    /** IResultCollector: llamado por los Workers. Idempotente por (corrida, tarea). */
    public void recibir(ResultadoTarea r) {
        Corrida c = actual;
        if (c == null || c.id != r.idCorrida) {
            Log.info("Master: resultado de la tarea %d de la corrida %d ignorado (no es la corrida en curso)",
                    r.numero, r.idCorrida);
            return;
        }
        Vuelo vuelo = c.enVuelo.remove(r.numero);
        if (vuelo != null) {
            vuelo.worker().cupo.release();
        }
        if (c.resultados.containsKey(r.numero)) {
            return; // duplicado: un reintento del Worker o una tarea que ya se habia reasignado
        }
        if (!r.exito) {
            Log.error("Master: %s fallo la tarea %d: %s", r.trabajador, r.numero, r.error);
            if (vuelo != null) {
                reasignar(c, vuelo.tarea(), r.error);
            }
            return;
        }
        c.workersQueTrabajaron.add(r.trabajador);
        c.resultados.put(r.numero, r);
        c.ultimoProgresoNs = System.nanoTime();
        // Si la tarea estaba de nuevo en la cola (se reasigno por plazo), ya no hace falta.
        c.pendientes.removeIf(t -> t.numero == r.numero);
    }

    private Resultado agregar(Corrida c, long t0) {
        AcumuladorBalance acumulador = new AcumuladorBalance(catalogo);
        for (TareaBalance t : c.tareas) {
            for (RangoMedidor rango : c.resultados.get(t.numero).rangos) {
                acumulador.registrarRango(c.anio, rango);
            }
        }
        List<BalanceMensual> balances = acumulador.balancesPorTransformador(estrategia);
        List<BalanceCircuito> circuitos = AcumuladorBalance.agregarPorCircuito(balances, estrategia.umbralPct());
        long duracionMs = (System.nanoTime() - t0) / 1_000_000L;
        Log.info("Master: %d tareas completas con %d Workers, %d reasignaciones", c.tareas.size(),
                c.workersQueTrabajaron.size(), c.reintentos.get());
        return new Resultado(balances, circuitos, acumulador.filas(), duracionMs, c.workersQueTrabajaron.size(),
                c.tareas.size(), c.reintentos.get());
    }

    /** Doce meses por bloques de transformadores ordenados por id; cada tarea lleva los medidores que debe leer. */
    List<TareaBalance> dividir(long idCorrida, int anio) {
        List<Transformador> ordenados = catalogo.transformadores().stream()
                .sorted(java.util.Comparator.comparing(Transformador::transformerId)).toList();
        int bloque = transformadoresPorTarea <= 0 ? Math.max(1, ordenados.size()) : transformadoresPorTarea;
        List<TareaBalance> tareas = new ArrayList<>();
        int numero = 0;
        for (int mes = 1; mes <= 12; mes++) {
            for (int i = 0; i < ordenados.size(); i += bloque) {
                List<Transformador> grupo = ordenados.subList(i, Math.min(ordenados.size(), i + bloque));
                Set<String> medidores = new HashSet<>();
                List<String> ids = new ArrayList<>();
                for (Transformador t : grupo) {
                    ids.add(t.transformerId());
                    medidores.add(t.macromedidorId());
                    for (Medidor m : catalogo.clientesDe(t.transformerId())) {
                        medidores.add(m.meterId());
                    }
                }
                tareas.add(new TareaBalance(idCorrida, ++numero, anio, mes, ids.toArray(new String[0]),
                        medidores.stream().sorted().toArray(String[]::new)));
            }
        }
        return tareas;
    }
}
