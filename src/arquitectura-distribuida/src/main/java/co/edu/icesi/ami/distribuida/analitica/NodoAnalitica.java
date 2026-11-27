package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.IConfigStorePrx;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;
import co.edu.icesi.ami.contrato.ResumenCorrida;
import co.edu.icesi.ami.distribuida.config.Argumentos;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.dominio.BalanceCircuito;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.persistencia.BaseDatos;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioParticiones;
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
 * Nodo 4. Analitica anual (SIMD logico con Fork/Join): MotorPerdidas (ILossAnalytics, puerto 10300) y LectorDataSet.
 *
 * Comandos: {@code analitica} (servicio), {@code balance} (una corrida desde la linea de comandos, para los
 * experimentos) y {@code validar} (compara la ultima corrida con balance_mensual_referencia.csv).
 */
public final class NodoAnalitica {

    private NodoAnalitica() {
    }

    private record Contexto(CatalogoTopologia catalogo, ITimeSeriesStorePrx almacen, MotorPerdidas motor,
            BaseDatos bdSeries, SelectorFuente fuentes) {
    }

    private static BaseDatos baseSeries(Configuracion cfg) {
        return new BaseDatos(cfg.texto("analitica.series.url", "jdbc:postgresql://localhost:5432/ami_series"),
                cfg.texto("analitica.series.usuario", "ami"), cfg.texto("analitica.series.clave", "ami"),
                cfg.zonaHoraria().getId(), null);
    }

    /** precargar solo tiene sentido en el servicio: en una corrida unica las paginas las traen las mismas tareas. */
    private static Contexto preparar(Configuracion cfg, Communicator com, String estrategiaOpcion,
            boolean precargar) {
        int espera = cfg.entero("analitica.espera_dependencias_s", 60);
        IConfigStorePrx config = esperar("IConfigStore", () -> IConfigStorePrx.checkedCast(com.stringToProxy(
                cfg.texto("analitica.config_store", "IConfigStore:tcp -h localhost -p 10200"))), espera);
        ITimeSeriesStorePrx almacen = esperar("ITimeSeriesStore", () -> ITimeSeriesStorePrx.checkedCast(
                com.stringToProxy(cfg.texto("analitica.time_series_store",
                        "ITimeSeriesStore:tcp -h localhost -p 10200"))), espera);
        CatalogoTopologia catalogo = Convertidores.aCatalogo(config.obtenerTopologia());
        EstrategiaClasificacion estrategia = EstrategiaClasificacion.desde(
                estrategiaOpcion != null ? estrategiaOpcion : cfg.texto("analitica.estrategia", "umbral"),
                cfg.decimal("perdidas.umbral_critico_pct", 8.0));
        BaseDatos bd = baseSeries(cfg);
        LectorDataSet lector = new LectorDataSet(bd, new RepositorioParticiones(cfg.zonaHoraria()),
                cfg.entero("analitica.fetch_size", 10000), cfg.entero("analitica.postgres_paralelo", 0));
        SelectorFuente fuentes = selector(cfg, lector, bd, precargar);
        MotorPerdidas motor = new MotorPerdidas(catalogo, fuentes::para, almacen, estrategia,
                cfg.entero("analitica.paralelismo", 0), cfg.entero("analitica.transformadores_por_tarea", 50));
        return new Contexto(catalogo, almacen, motor, bd, fuentes);
    }

    private static SelectorFuente selector(Configuracion cfg, LectorDataSet lector, BaseDatos bd,
            boolean precargar) {
        String fuente = cfg.texto("analitica.fuente", "columnar");
        if (!fuente.equals("columnar") && !fuente.equals("postgres")) {
            throw new IllegalArgumentException("analitica.fuente debe ser columnar o postgres: " + fuente);
        }
        return new SelectorFuente(lector, bd, cfg.ruta("analitica.columnar.directorio", "datos/columnar"),
                fuente.equals("columnar"),
                precargar && cfg.booleano("analitica.columnar.precargar", true));
    }

    // ------------------------------------------------------------------ almacen columnar

    /** Construye en el disco del nodo 4 la copia columnar del historico que esta en PostgreSQL. */
    public static int columnar(Configuracion cfg, Argumentos a) throws Exception {
        int anio = Integer.parseInt(a.opcion("anio", "2025"));
        Path raiz = cfg.ruta("analitica.columnar.directorio", "datos/columnar");
        try (BaseDatos bd = baseSeries(cfg)) {
            LectorDataSet lector = new LectorDataSet(bd, new RepositorioParticiones(cfg.zonaHoraria()),
                    cfg.entero("analitica.fetch_size", 10000), cfg.entero("analitica.postgres_paralelo", 0));
            long version = new SelectorFuente(lector, bd, raiz, true, false).versionHistorico();
            long t0 = System.nanoTime();
            long filas = AlmacenColumnar.construir(lector, raiz, anio, version,
                    cfg.entero("analitica.columnar.hilos_construccion", 4));
            Log.info("Almacen columnar %d listo en %s: %,d filas en %,d s", anio, raiz.toAbsolutePath(), filas,
                    (System.nanoTime() - t0) / 1_000_000_000L);
            if (filas == 0) {
                Log.error("El historico de %d esta vacio: importe la muestra antes de construir el almacen", anio);
                return 1;
            }
        }
        return 0;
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

    // ------------------------------------------------------------------ servicio

    public static int servir(Configuracion cfg) throws Exception {
        try (Communicator com = ArranqueIce.crear(cfg, "analitica")) {
            Runnable listo = ArranqueIce.instalarGancho(com, "analitica");
            try {
                Contexto ctx = preparar(cfg, com, null, true);
                try (BaseDatos bd = ctx.bdSeries()) {
                    ctx.fuentes().para(cfg.entero("analitica.anio_precarga", 2025));
                    String endpoints = cfg.texto("analitica.endpoints", "tcp -h 0.0.0.0 -p 10300");
                    ObjectAdapter adaptador = com.createObjectAdapterWithEndpoints("Analitica", endpoints);
                    adaptador.add(ctx.motor(), Util.stringToIdentity("ILossAnalytics"));
                    adaptador.activate();
                    Log.info("Nodo 4 listo: ILossAnalytics en %s | paralelismo %s | %d transformadores",
                            endpoints, cfg.entero("analitica.paralelismo", 0) == 0 ? "nucleos ("
                                    + Runtime.getRuntime().availableProcessors() + ")"
                                    : cfg.entero("analitica.paralelismo", 0), ctx.catalogo().transformadores().size());
                    com.waitForShutdown();
                    ctx.motor().cerrar();
                }
            } finally {
                listo.run();
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------ balance desde la linea de comandos

    public static int balance(Configuracion cfg, Argumentos a) throws Exception {
        int anio = Integer.parseInt(a.opcion("anio", "2025"));
        try (Communicator com = ArranqueIce.crear(cfg, "analitica")) {
            Contexto ctx = preparar(cfg, com, a.opcion("estrategia", null), false);
            try (BaseDatos bd = ctx.bdSeries()) {
                Log.info("Balance con Fork/Join (anio %d)", anio);
                ResumenCorrida r = ctx.motor().ejecutar(anio);
                CalculadorBalanceForkJoin.Resultado det = ctx.motor().ultimoResultado();
                for (BalanceMensual b : ctx.motor().criticos(det)) {
                    Log.info("  CRITICO %d-%02d %s (%s): %.2f %% (tamper %d)", b.anio(), b.mes(), b.transformerId(),
                            b.circuitId(), b.porcentajePerdidas(), b.alarmasTamper());
                }
                for (BalanceCircuito b : ctx.motor().circuitosCriticos(det)) {
                    Log.info("  CIRCUITO CRITICO %d-%02d %s: %.2f %% agregado, %d de %d transformadores criticos",
                            b.anio(), b.mes(), b.circuitId(), b.porcentajePerdidas(), b.transformadoresCriticos(),
                            b.transformadores());
                }
                registrarCorrida(cfg, r, det, ctx.motor().ultimaFuente());
            }
        }
        return 0;
    }

    private static void registrarCorrida(Configuracion cfg, ResumenCorrida r,
            CalculadorBalanceForkJoin.Resultado det, String fuente) throws IOException {
        Path dir = cfg.ruta("metricas.directorio", "resultados");
        Files.createDirectories(dir);
        Path archivo = dir.resolve("balance-distribuida.csv");
        boolean nuevo = !Files.exists(archivo);
        try (BufferedWriter w = Files.newBufferedWriter(archivo, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND)) {
            if (nuevo) {
                w.write("instante,implementacion,id_corrida,estrategia,umbral_pct,filas,duracion_ms,filas_por_s,"
                        + "balances,criticos,memoria_usada_mb,nucleos,paralelismo,unidades,fuente\n");
            }
            Runtime rt = Runtime.getRuntime();
            w.write(String.format(Locale.ROOT, "%s,%s,%d,%s,%.2f,%d,%d,%.0f,%d,%d,%d,%d,%d,%d,%s%n", Instant.now(),
                    r.implementacion, r.idCorrida, r.estrategia, r.umbralPct, r.filasLeidas, r.duracionMs,
                    r.filasLeidas * 1000.0 / Math.max(1, r.duracionMs), det.balances().size(),
                    r.criticosTransformador, (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024),
                    rt.availableProcessors(), det.paralelismo(), det.unidades(), fuente));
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
