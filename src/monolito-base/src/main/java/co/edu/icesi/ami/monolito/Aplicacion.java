package co.edu.icesi.ami.monolito;

import co.edu.icesi.ami.monolito.analitica.CalculadorBalanceSecuencial;
import co.edu.icesi.ami.monolito.analitica.EstrategiaClasificacion;
import co.edu.icesi.ami.monolito.analitica.ValidadorContraReferencia;
import co.edu.icesi.ami.monolito.config.Argumentos;
import co.edu.icesi.ami.monolito.config.Configuracion;
import co.edu.icesi.ami.monolito.consola.ServidorConsola;
import co.edu.icesi.ami.monolito.dominio.BalanceCircuito;
import co.edu.icesi.ami.monolito.dominio.BalanceMensual;
import co.edu.icesi.ami.monolito.dominio.Clasificacion;
import co.edu.icesi.ami.monolito.estado.EstadoRed;
import co.edu.icesi.ami.monolito.estado.GestorAlarmas;
import co.edu.icesi.ami.monolito.importacion.ImportadorDatosPiloto;
import co.edu.icesi.ami.monolito.ingesta.RecepcionDatagramasI;
import co.edu.icesi.ami.monolito.ingesta.ServicioIngesta;
import co.edu.icesi.ami.monolito.ingesta.ValidadorDatagrama;
import co.edu.icesi.ami.monolito.metricas.RegistroMetricas;
import co.edu.icesi.ami.monolito.persistencia.BaseDatos;
import co.edu.icesi.ami.monolito.persistencia.RepositorioAlarmas;
import co.edu.icesi.ami.monolito.persistencia.RepositorioBalance;
import co.edu.icesi.ami.monolito.persistencia.RepositorioEstado;
import co.edu.icesi.ami.monolito.persistencia.RepositorioLecturas;
import co.edu.icesi.ami.monolito.persistencia.RepositorioTopologia;
import co.edu.icesi.ami.monolito.topologia.CatalogoTopologia;
import co.edu.icesi.ami.monolito.util.Log;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.InitializationData;
import com.zeroc.Ice.ObjectAdapter;
import com.zeroc.Ice.Util;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Monolito base: un solo proceso con cuatro comandos.
 *
 * <pre>
 * servir   --config config/application.yaml
 * importar --config ... --origen CARPETA [--telemetria ARCHIVO] [--solo-topologia] [--reemplazar]
 * balance  --config ... [--anio 2025] [--estrategia umbral|umbral_y_alarma]
 * validar  --config ... --referencia balance_mensual_referencia.csv [--corrida N]
 * </pre>
 */
public final class Aplicacion {

    private Aplicacion() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        int codigo;
        try {
            Argumentos a = Argumentos.interpretar(args);
            codigo = switch (a.comando()) {
                case "servir" -> servir(a);
                case "importar" -> importar(a);
                case "balance" -> balance(a);
                case "validar" -> validar(a);
                default -> {
                    ayuda();
                    yield a.comando().equals("ayuda") ? 0 : 2;
                }
            };
        } catch (IllegalArgumentException | IllegalStateException e) {
            Log.error("%s", e.getMessage());
            codigo = 2;
        } catch (Exception e) {
            Log.error("%s", e);
            e.printStackTrace();
            codigo = 1;
        }
        System.exit(codigo);
    }

    private static Configuracion configuracion(Argumentos a) throws IOException {
        Path ruta = Path.of(a.opcion("config", "config/application.yaml"));
        Configuracion cfg = Configuracion.cargar(ruta);
        Log.info("Configuracion %s | base de datos %s", ruta, cfg.baseDatos().url());
        return cfg;
    }

    private static CatalogoTopologia cargarCatalogo(BaseDatos bd) throws SQLException, IOException {
        bd.crearEsquema();
        CatalogoTopologia catalogo;
        try (Connection c = bd.nuevaConexion()) {
            catalogo = new RepositorioTopologia().cargar(c);
        }
        if (catalogo.estaVacio()) {
            throw new IllegalStateException(
                    "La topologia esta vacia. Ejecute primero: importar --origen <carpeta de muestra> --solo-topologia");
        }
        return catalogo;
    }

    // ---------------------------------------------------------------- servir

    private static int servir(Argumentos a) throws Exception {
        Configuracion cfg = configuracion(a);
        BaseDatos bd = new BaseDatos(cfg.baseDatos(), cfg.zonaHoraria().getId());
        CatalogoTopologia catalogo = cargarCatalogo(bd);
        RepositorioEstado repoEstado = new RepositorioEstado();
        RepositorioAlarmas repoAlarmas = new RepositorioAlarmas();
        EstadoRed estadoRed;
        try (Connection c = bd.nuevaConexion()) {
            estadoRed = new EstadoRed(catalogo, repoEstado.cargarTodos(c));
        }
        Log.info("Topologia: %d circuitos, %d transformadores, %d medidores, zonas %s",
                catalogo.circuitos().size(), catalogo.transformadores().size(), catalogo.cantidadMedidores(),
                catalogo.zonas());

        RegistroMetricas metricas = new RegistroMetricas(cfg.metricas().directorio(), "monolito",
                cfg.metricas().intervaloReporteS(), cfg.metricas().registrarCadaDatagrama());
        ServicioIngesta servicio = new ServicioIngesta(bd, catalogo, estadoRed,
                new ValidadorDatagrama(catalogo, cfg.ingesta().voltajeMax(), cfg.ingesta().potenciaMaxKw()),
                new RepositorioLecturas(), repoAlarmas, repoEstado);
        GestorAlarmas gestorAlarmas = new GestorAlarmas(bd, estadoRed, repoAlarmas, repoEstado);
        ServidorConsola consola = new ServidorConsola(cfg, bd, catalogo, estadoRed, gestorAlarmas, metricas);

        InitializationData init = new InitializationData();
        init.properties = Util.createProperties();
        cfg.propiedadesIce().forEach(init.properties::setProperty);

        CountDownLatch cerrado = new CountDownLatch(1);
        try (Communicator comunicador = Util.initialize(init)) {
            // Con SIGTERM (scripts/detener.sh) se detiene Ice y se espera el cierre ordenado de abajo,
            // para no perder las ultimas filas de las metricas.
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                Log.info("Deteniendo el monolito...");
                comunicador.shutdown();
                try {
                    cerrado.await(15, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "apagado"));

            ObjectAdapter adaptador = comunicador.createObjectAdapterWithEndpoints(
                    cfg.ingesta().adaptador(), cfg.ingesta().endpoints());
            adaptador.add(new RecepcionDatagramasI(servicio, metricas), Util.stringToIdentity(cfg.ingesta().identidad()));
            adaptador.activate();
            consola.iniciar();
            Log.info("Ingesta Ice lista: %s:%s | hilos del servidor Ice: %s", cfg.ingesta().identidad(),
                    cfg.ingesta().endpoints(), init.properties.getPropertyWithDefault("Ice.ThreadPool.Server.Size", "1"));
            comunicador.waitForShutdown();
        } finally {
            consola.close();
            metricas.close();
            bd.close();
            Log.info("Monolito detenido. Aceptados %d, duplicados %d, rechazados %d, errores %d",
                    metricas.total(RegistroMetricas.Resultado.ACEPTADO),
                    metricas.total(RegistroMetricas.Resultado.DUPLICADO),
                    metricas.total(RegistroMetricas.Resultado.RECHAZADO),
                    metricas.total(RegistroMetricas.Resultado.ERROR));
            cerrado.countDown();
        }
        return 0;
    }

    // ---------------------------------------------------------------- importar

    private static int importar(Argumentos a) throws Exception {
        Configuracion cfg = configuracion(a);
        Path origen = Path.of(a.requerida("origen"));
        try (BaseDatos bd = new BaseDatos(cfg.baseDatos(), cfg.zonaHoraria().getId())) {
            ImportadorDatosPiloto importador = new ImportadorDatosPiloto(cfg, bd);
            CatalogoTopologia catalogo = importador.importarTopologia(origen);
            if (a.bandera("solo-topologia")) {
                return 0;
            }
            Path telemetria = Path.of(a.opcion("telemetria", origen.toString()));
            Path carpetaTelemetria = Files.isDirectory(telemetria) ? telemetria : null;
            if (carpetaTelemetria == null) {
                // Archivo suelto (por ejemplo data/sample/dev_200k.parquet): se copia la ruta tal cual.
                importador.importarTelemetria(telemetria.getParent(), catalogo, a.bandera("reemplazar"),
                        telemetria);
            } else {
                importador.importarTelemetria(carpetaTelemetria, catalogo, a.bandera("reemplazar"), null);
            }
            importador.verificar();
        }
        return 0;
    }

    // ---------------------------------------------------------------- balance

    private static int balance(Argumentos a) throws Exception {
        Configuracion cfg = configuracion(a);
        String anioTexto = a.opcion("anio", null);
        Integer anio = anioTexto == null ? null : Integer.valueOf(anioTexto);
        EstrategiaClasificacion estrategia = EstrategiaClasificacion.desde(
                a.opcion("estrategia", cfg.analitica().estrategia()), cfg.perdidas().umbralCriticoPct());

        try (BaseDatos bd = new BaseDatos(cfg.baseDatos(), cfg.zonaHoraria().getId())) {
            CatalogoTopologia catalogo = cargarCatalogo(bd);
            Log.info("Balance secuencial (estrategia %s, umbral %.2f %%, anio %s)", estrategia.nombre(),
                    estrategia.umbralPct(), anio == null ? "todos" : anio);
            CalculadorBalanceSecuencial calculador = new CalculadorBalanceSecuencial(bd, catalogo, estrategia,
                    cfg.analitica().fetchSize(), cfg.implementacion());
            CalculadorBalanceSecuencial.Resultado r = calculador.ejecutar(anio);

            long criticos = r.balances().stream().filter(b -> b.clasificacion() == Clasificacion.CRITICO).count();
            long circuitosCriticos = r.circuitos().stream()
                    .filter(b -> b.clasificacion() == Clasificacion.CRITICO).count();
            Log.info("Corrida %d: %,d filas en %,d ms (%,.0f filas/s)", r.idCorrida(), r.filasLeidas(),
                    r.duracionMs(), r.filasLeidas() * 1000.0 / Math.max(1, r.duracionMs()));
            Log.info("  %d balances transformador-mes, %d criticos | %d balances circuito-mes, %d criticos",
                    r.balances().size(), criticos, r.circuitos().size(), circuitosCriticos);
            for (BalanceMensual b : r.balances()) {
                if (b.clasificacion() == Clasificacion.CRITICO) {
                    Log.info("  CRITICO %d-%02d %s (%s): %.2f %% (tamper %d)", b.anio(), b.mes(), b.transformerId(),
                            b.circuitId(), b.porcentajePerdidas(), b.alarmasTamper());
                }
            }
            for (BalanceCircuito b : r.circuitos()) {
                if (b.clasificacion() == Clasificacion.CRITICO) {
                    Log.info("  CIRCUITO CRITICO %d-%02d %s: %.2f %% agregado, %d de %d transformadores criticos",
                            b.anio(), b.mes(), b.circuitId(), b.porcentajePerdidas(), b.transformadoresCriticos(),
                            b.transformadores());
                }
            }
            registrarCorrida(cfg, r, estrategia);
        }
        return 0;
    }

    private static void registrarCorrida(Configuracion cfg, CalculadorBalanceSecuencial.Resultado r,
            EstrategiaClasificacion e) throws IOException {
        Path dir = cfg.metricas().directorio();
        Files.createDirectories(dir);
        Path archivo = dir.resolve("balance.csv");
        boolean nuevo = !Files.exists(archivo);
        try (BufferedWriter w = Files.newBufferedWriter(archivo, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            if (nuevo) {
                w.write("instante,implementacion,id_corrida,estrategia,umbral_pct,filas,duracion_ms,filas_por_s,"
                        + "balances,criticos,memoria_usada_mb,nucleos\n");
            }
            Runtime rt = Runtime.getRuntime();
            long memoriaMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
            w.write(String.format(Locale.ROOT, "%s,%s,%d,%s,%.2f,%d,%d,%.0f,%d,%d,%d,%d%n", Instant.now(),
                    cfg.implementacion(), r.idCorrida(), e.nombre(), e.umbralPct(), r.filasLeidas(), r.duracionMs(),
                    r.filasLeidas() * 1000.0 / Math.max(1, r.duracionMs()), r.balances().size(),
                    r.balances().stream().filter(b -> b.clasificacion() == Clasificacion.CRITICO).count(),
                    memoriaMb, rt.availableProcessors()));
        }
        Log.info("Resumen agregado a %s", archivo);
    }

    // ---------------------------------------------------------------- validar

    private static int validar(Argumentos a) throws Exception {
        Configuracion cfg = configuracion(a);
        Path referencia = Path.of(a.requerida("referencia"));
        double tolerancia = Double.parseDouble(a.opcion("tolerancia",
                String.valueOf(cfg.perdidas().toleranciaValidacionPct())));
        List<BalanceMensual> calculados;
        long id;
        try (BaseDatos bd = new BaseDatos(cfg.baseDatos(), cfg.zonaHoraria().getId());
                Connection c = bd.nuevaConexion()) {
            RepositorioBalance repo = new RepositorioBalance();
            String corrida = a.opcion("corrida", null);
            OptionalLong ultima = corrida == null ? repo.ultimaCorrida(c) : OptionalLong.of(Long.parseLong(corrida));
            if (ultima.isEmpty()) {
                throw new IllegalStateException("No hay corridas de balance. Ejecute primero el comando balance.");
            }
            id = ultima.getAsLong();
            calculados = repo.balances(c, id);
        }

        ValidadorContraReferencia.Informe inf = ValidadorContraReferencia.comparar(
                ValidadorContraReferencia.leerReferencia(referencia), calculados, tolerancia);

        Path dir = cfg.metricas().directorio();
        Files.createDirectories(dir);
        Path salida = dir.resolve("validacion-corrida-" + id + ".csv");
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

        Log.info("Validacion de la corrida %d contra %s (tolerancia %.4f %%)", id, referencia, tolerancia);
        Log.info("  filas comparadas %d, correctas %d, omitidas (meses o transformadores sin calculo) %d",
                inf.comparaciones().size(), inf.correctas(), inf.omitidas());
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

    private static void ayuda() {
        System.out.println("""
                Monolito base Smart Grid AMI

                Uso: java -jar monolito-base-all.jar <comando> [opciones]

                Comandos:
                  servir    --config config/application.yaml
                            Ingesta Ice sincrona (IRecepcionDatagramas) y consola web por polling.
                  importar  --config ... --origen CARPETA [--telemetria ARCHIVO|CARPETA] [--solo-topologia] [--reemplazar]
                            Carga topologia (circuitos, transformadores, medidores) y telemetria historica.
                  balance   --config ... [--anio 2025] [--estrategia umbral|umbral_y_alarma]
                            Balance energetico mensual secuencial y clasificacion de criticos.
                  validar   --config ... --referencia balance_mensual_referencia.csv [--corrida N] [--tolerancia 0.01]
                            Compara el balance con la referencia de los profesores.

                Variables de entorno: AMI_DB_URL, AMI_DB_USUARIO, AMI_DB_CLAVE sobrescriben la base de datos.
                """);
    }
}
