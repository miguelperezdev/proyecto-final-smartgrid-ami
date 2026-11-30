package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.BalanceEnCurso;
import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.IConfigStorePrx;
import co.edu.icesi.ami.contrato.IResultCollectorPrx;
import co.edu.icesi.ami.contrato.ITaskAssignPrx;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;
import co.edu.icesi.ami.contrato.ILossAnalyticsPrx;
import co.edu.icesi.ami.contrato.ResumenCorrida;
import co.edu.icesi.ami.distribuida.config.Argumentos;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.persistencia.BaseDatos;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.ArranqueIce;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.LocalException;
import com.zeroc.Ice.ObjectAdapter;
import com.zeroc.Ice.Util;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Nodo 4. Master analitico (Master/Worker): MotorPerdidas (ILossAnalytics) e IResultCollector en el puerto 10300.
 * Reparte el balance entre los WorkerPerdidas del nodo 6 (ITaskAssign), que se listan en
 * {@code analitica.trabajadores}.
 *
 * Comandos: {@code analitica} (servicio), {@code balance} (pide una corrida al servicio y espera el resultado, para los
 * experimentos), {@code validar} (compara la ultima corrida con balance_mensual_referencia.csv) e {@code importar}.
 */
public final class NodoAnalitica {

    private NodoAnalitica() {
    }

    private static final class Contexto {
        final CatalogoTopologia catalogo;
        final MotorPerdidas motor;
        final CoordinadorBalance coordinador;
        final List<String> workers;

        Contexto(CatalogoTopologia catalogo, MotorPerdidas motor, CoordinadorBalance coordinador,
                List<String> workers) {
            this.catalogo = catalogo;
            this.motor = motor;
            this.coordinador = coordinador;
            this.workers = workers;
        }
    }

    private static Contexto preparar(Configuracion cfg, Communicator com) {
        int espera = cfg.entero("analitica.espera_dependencias_s", 60);
        IConfigStorePrx config = esperar("IConfigStore", () -> IConfigStorePrx.checkedCast(com.stringToProxy(
                cfg.texto("analitica.config_store", "IConfigStore:tcp -h localhost -p 10200"))), espera);
        ITimeSeriesStorePrx almacen = esperar("ITimeSeriesStore", () -> ITimeSeriesStorePrx.checkedCast(
                com.stringToProxy(cfg.texto("analitica.time_series_store",
                        "ITimeSeriesStore:tcp -h localhost -p 10200"))), espera);
        CatalogoTopologia catalogo = Convertidores.aCatalogo(config.obtenerTopologia());
        EstrategiaClasificacion estrategia = EstrategiaClasificacion.desde(
                cfg.texto("analitica.estrategia", "umbral"), cfg.decimal("perdidas.umbral_critico_pct", 8.0));

        // Cada Worker se alcanza por ITaskAssign; se le entrega el IResultCollector publicado de este Master.
        IResultCollectorPrx colector = IResultCollectorPrx.uncheckedCast(com.stringToProxy(
                cfg.texto("analitica.colector_publicado", "IResultCollector:tcp -h localhost -p 10300")));
        List<String> endpoints = cfg.lista("analitica.trabajadores");
        if (endpoints.isEmpty()) {
            throw new IllegalArgumentException("analitica.trabajadores esta vacio: liste los ITaskAssign de los "
                    + "Workers (nodo 6), por ejemplo \"ITaskAssign:tcp -h localhost -p 10310\"");
        }
        List<TrabajadorRemoto> workers = new ArrayList<>();
        for (String e : endpoints) {
            ITaskAssignPrx proxy = ITaskAssignPrx.uncheckedCast(com.stringToProxy(e)).ice_invocationTimeout(10_000);
            workers.add(new TrabajadorIce(e, proxy, colector));
        }
        CoordinadorBalance coordinador = new CoordinadorBalance(catalogo, estrategia, workers,
                cfg.entero("analitica.transformadores_por_tarea", 20), cfg.entero("analitica.tareas_por_worker", 4),
                cfg.largo("analitica.plazo_tarea_s", 120) * 1000L, cfg.entero("analitica.max_reintentos", 3));
        return new Contexto(catalogo, new MotorPerdidas(coordinador, almacen, estrategia), coordinador, endpoints);
    }

    private static <T> T esperar(String nombre, java.util.function.Supplier<T> intento, int segundos) {
        long limite = System.currentTimeMillis() + segundos * 1000L;
        while (true) {
            try {
                return intento.get();
            } catch (LocalException e) {
                if (System.currentTimeMillis() > limite) {
                    throw new IllegalStateException("No responde " + nombre + " tras " + segundos + " s: " + e, e);
                }
                Log.info("Esperando a %s...", nombre);
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ie);
                }
            }
        }
    }

    // ------------------------------------------------------------------ servicio (Master)

    public static int servir(Configuracion cfg) throws Exception {
        try (Communicator com = ArranqueIce.crear(cfg, "analitica")) {
            Runnable listo = ArranqueIce.instalarGancho(com, "analitica");
            try {
                Contexto ctx = preparar(cfg, com);
                String endpoints = cfg.texto("analitica.endpoints", "tcp -h 0.0.0.0 -p 10300");
                ObjectAdapter adaptador = com.createObjectAdapterWithEndpoints("Analitica", endpoints);
                adaptador.add(ctx.motor, Util.stringToIdentity("ILossAnalytics"));
                adaptador.add(new ColectorResultados(ctx.coordinador), Util.stringToIdentity("IResultCollector"));
                adaptador.activate();
                Log.info("Nodo 4 (Master) listo: ILossAnalytics e IResultCollector en %s | %d transformadores | "
                        + "Workers: %s", endpoints, ctx.catalogo.transformadores().size(), ctx.workers);
                com.waitForShutdown();
                ctx.motor.cerrar();
            } finally {
                listo.run();
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------ balance desde la linea de comandos

    /**
     * Pide una corrida al Master en servicio (ILossAnalytics, puerto 10300) y espera a que termine. El calculo lo hacen
     * los Workers; esta orden solo lo dispara y registra el resumen en resultados/balance-distribuida.csv.
     */
    public static int balance(Configuracion cfg, Argumentos a) throws Exception {
        int anio = Integer.parseInt(a.opcion("anio", "2025"));
        try (Communicator com = ArranqueIce.crear(cfg, "analitica")) {
            ILossAnalyticsPrx master = esperar("ILossAnalytics", () -> ILossAnalyticsPrx.checkedCast(
                    com.stringToProxy(cfg.texto("analitica.master", "ILossAnalytics:tcp -h localhost -p 10300"))),
                    cfg.entero("analitica.espera_dependencias_s", 60));
            long id;
            try {
                id = master.iniciarBalance(anio);
            } catch (BalanceEnCurso e) {
                id = e.idEjecucion;
                Log.info("Ya hay una corrida en curso (%d): se espera a que termine", id);
            }
            Log.info("Balance con Master/Worker (anio %d, corrida %d)", anio, id);
            ResumenCorrida r;
            long limite = System.currentTimeMillis() + cfg.largo("analitica.espera_balance_s", 3600) * 1000L;
            while (true) {
                r = master.estadoBalance();
                if (r.idCorrida == id && !"EN_CURSO".equals(r.estado)) {
                    break;
                }
                if (System.currentTimeMillis() > limite) {
                    throw new IllegalStateException("La corrida " + id + " no termino a tiempo");
                }
                Thread.sleep(200);
            }
            if (!"TERMINADA".equals(r.estado)) {
                Log.error("Corrida %d %s: %s", r.idCorrida, r.estado, r.detalle);
                return 1;
            }
            FilaBalance[] filas = master.consultarBalance(anio, 0);
            int balances = 0;
            for (FilaBalance f : filas) {
                if ("TRANSFORMADOR".equals(f.nivel)) {
                    balances++;
                    if (f.critico) {
                        Log.info("  CRITICO %d-%02d %s (%s): %.2f %% (tamper %d)", f.anio, f.mes, f.idTransformador,
                                f.circuitId, f.porcentaje, f.alarmasTamper);
                    }
                } else if (f.critico) {
                    Log.info("  CIRCUITO CRITICO %d-%02d %s: %.2f %% agregado, %d de %d transformadores criticos",
                            f.anio, f.mes, f.circuitId, f.porcentaje, f.transformadoresCriticos, f.transformadores);
                }
            }
            Log.info("Corrida %d terminada en %,d ms: %,d filas con %d Workers (%s)", r.idCorrida, r.duracionMs,
                    r.filasLeidas, r.paralelismo, r.detalle);
            registrarCorrida(cfg, r, balances);
        }
        return 0;
    }

    private static void registrarCorrida(Configuracion cfg, ResumenCorrida r, int balances) throws IOException {
        Path dir = cfg.ruta("metricas.directorio", "resultados");
        Files.createDirectories(dir);
        Path archivo = dir.resolve("balance-distribuida.csv");
        boolean nuevo = !Files.exists(archivo);
        try (BufferedWriter w = Files.newBufferedWriter(archivo, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND)) {
            if (nuevo) {
                w.write("instante,implementacion,id_corrida,estrategia,umbral_pct,filas,duracion_ms,filas_por_s,"
                        + "balances,criticos,workers,detalle\n");
            }
            w.write(String.format(Locale.ROOT, "%s,%s,%d,%s,%.2f,%d,%d,%.0f,%d,%d,%d,%s%n", Instant.now(),
                    r.implementacion, r.idCorrida, r.estrategia, r.umbralPct, r.filasLeidas, r.duracionMs,
                    r.filasLeidas * 1000.0 / Math.max(1, r.duracionMs), balances, r.criticosTransformador,
                    r.paralelismo, r.detalle.replace(',', ';')));
        }
        Log.info("Resumen agregado a %s", archivo);
    }

    // ------------------------------------------------------------------ validar

    public static int validar(Configuracion cfg, Argumentos a) throws Exception {
        Path referencia = Path.of(a.requerida("referencia"));
        double tolerancia = Double.parseDouble(a.opcion("tolerancia",
                String.valueOf(cfg.decimal("perdidas.tolerancia_validacion_pct", 0.01))));
        int anio = Integer.parseInt(a.opcion("anio", "2025"));
        try (Communicator com = ArranqueIce.crear(cfg, "analitica")) {
            ITimeSeriesStorePrx almacen = esperar("ITimeSeriesStore", () -> ITimeSeriesStorePrx.checkedCast(
                    com.stringToProxy(cfg.texto("analitica.time_series_store",
                            "ITimeSeriesStore:tcp -h localhost -p 10200"))), 30);
            ResumenCorrida corrida = almacen.ultimaCorrida();
            if (corrida.idCorrida == 0) {
                throw new IllegalStateException("No hay corridas de balance. Ejecute primero el comando balance.");
            }
            List<BalanceMensual> calculados = new ArrayList<>();
            for (FilaBalance f : almacen.consultarBalance(anio, 0)) {
                if ("TRANSFORMADOR".equals(f.nivel)) {
                    calculados.add(Convertidores.aBalance(f));
                }
            }
            ValidadorContraReferencia.Informe inf = ValidadorContraReferencia.comparar(
                    ValidadorContraReferencia.leerReferencia(referencia), calculados, tolerancia);

            Path dir = cfg.ruta("metricas.directorio", "resultados");
            Files.createDirectories(dir);
            Path salida = dir.resolve("validacion-distribuida-corrida-" + corrida.idCorrida + ".csv");
            try (BufferedWriter w = Files.newBufferedWriter(salida, StandardCharsets.UTF_8)) {
                w.write("mes,transformer_id,inyectada_ref,inyectada_calc,dif_inyectada_pct,registrada_ref,"
                        + "registrada_calc,dif_registrada_pct,pct_ref,pct_calc,clase_ref,clase_calc,correcta,motivo\n");
                for (ValidadorContraReferencia.Comparacion x : inf.comparaciones()) {
                    var r = x.referencia();
                    var b = x.calculado();
                    w.write(String.format(Locale.ROOT, "%d,%s,%.2f,%s,%.5f,%.2f,%s,%.5f,%.2f,%s,%s,%s,%s,%s%n",
                            r.mes(), r.transformerId(), r.inyectada(),
                            b == null ? "" : String.format(Locale.ROOT, "%.2f", b.energiaInyectadaKwh()),
                            x.difInyectadaPct(), r.registrada(),
                            b == null ? "" : String.format(Locale.ROOT, "%.2f", b.energiaRegistradaKwh()),
                            x.difRegistradaPct(), r.porcentaje(),
                            b == null ? "" : String.format(Locale.ROOT, "%.4f", b.porcentajePerdidas()),
                            r.clasificacion(), b == null ? "" : b.clasificacion(), x.correcta(),
                            x.motivo().replace(',', ';')));
                }
            }
            Log.info("Validacion de la corrida %d contra %s (tolerancia %.4f %%)", corrida.idCorrida, referencia,
                    tolerancia);
            Log.info("  filas comparadas %d, correctas %d, omitidas %d", inf.comparaciones().size(), inf.correctas(),
                    inf.omitidas());
            Log.info("  diferencia maxima: inyectada %.5f %%, registrada %.5f %%, porcentaje %.4f puntos",
                    inf.maxAbs(ValidadorContraReferencia.Comparacion::difInyectadaPct),
                    inf.maxAbs(ValidadorContraReferencia.Comparacion::difRegistradaPct),
                    inf.maxAbs(ValidadorContraReferencia.Comparacion::difPorcentajePuntos));
            inf.comparaciones().stream().filter(x -> !x.correcta()).limit(20).forEach(x ->
                    Log.error("  mes %d %s: %s", x.referencia().mes(), x.referencia().transformerId(), x.motivo()));
            Log.info("  detalle en %s", salida);
            Log.info(inf.aprobado() ? "VALIDACION APROBADA" : "VALIDACION FALLIDA");
            return inf.aprobado() ? 0 : 1;
        }
    }

    // ------------------------------------------------------------------ importar

    public static int importar(Configuracion cfg, Argumentos a) throws Exception {
        Path origen = Path.of(a.requerida("origen"));
        try (BaseDatos bdConfig = co.edu.icesi.ami.distribuida.almacenamiento.NodoAlmacenamiento.baseConfig(cfg);
                BaseDatos bdSeries = co.edu.icesi.ami.distribuida.almacenamiento.NodoAlmacenamiento.baseSeries(cfg)) {
            var importador = new co.edu.icesi.ami.distribuida.importacion.ImportadorDatosPiloto(cfg, bdConfig, bdSeries);
            CatalogoTopologia catalogo = importador.importarTopologia(origen);
            if (a.bandera("solo-topologia")) {
                return 0;
            }
            Path telemetria = Path.of(a.opcion("telemetria", origen.toString()));
            if (Files.isDirectory(telemetria)) {
                importador.importarTelemetria(telemetria, catalogo, a.bandera("reemplazar"), null);
            } else {
                importador.importarTelemetria(telemetria.getParent(), catalogo, a.bandera("reemplazar"), telemetria);
            }
            importador.verificar();
        }
        return 0;
    }
}
