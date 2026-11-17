package co.edu.icesi.ami.simulador;

import co.edu.icesi.ami.contrato.IRecepcionDatagramasPrx;
import co.edu.icesi.ami.simulador.config.ConfiguracionSimulador;
import co.edu.icesi.ami.simulador.dispositivos.CargadorTopologia;
import co.edu.icesi.ami.simulador.dispositivos.DispositivoSimulado;
import co.edu.icesi.ami.simulador.eventos.SelectorEventos;
import co.edu.icesi.ami.simulador.metricas.MetricasSimulador;
import co.edu.icesi.ami.simulador.trafico.GeneradorCarga;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.InitializationData;
import com.zeroc.Ice.Util;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Simulador concurrente de dispositivos AMI. Solo se comunica por red: --target cambia el destino, no el trafico.
 *
 * <pre>
 * java -jar simulador-ami-all.jar --config config/simulacion.yaml --target monolith [--modo nominal|rafaga]
 *      [--endpoint "IRecepcionDatagramas:tcp -h HOST -p 9000"] [--duracion S] [--tasa DPS] [--hilos N] [--lote N]
 *      [--topologia CARPETA] [--forzar-last-gasp N] [--forzar-tamper N]
 * </pre>
 */
public final class Simulador {

    private Simulador() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        Map<String, String> op = opciones(args);
        if (op.containsKey("ayuda")) {
            System.out.println("Uso: --config config/simulacion.yaml --target monolith|distributed [--modo nominal|rafaga]"
                    + " [--endpoint PROXY] [--duracion S] [--tasa DPS] [--hilos N] [--lote N] [--topologia CARPETA]"
                    + " [--forzar-last-gasp N] [--forzar-tamper N]");
            return;
        }
        ConfiguracionSimulador cfg = ConfiguracionSimulador.cargar(Path.of(op.getOrDefault("config",
                "config/simulacion.yaml")));

        String target = op.getOrDefault("target", cfg.objetivoPorDefecto());
        String endpoint = op.getOrDefault("endpoint", cfg.objetivos().get(target));
        if (endpoint == null) {
            throw new IllegalArgumentException("Destino desconocido: " + target + ". Opciones: " + cfg.objetivos().keySet());
        }
        String modo = op.getOrDefault("modo", "nominal");
        int hilos = Integer.parseInt(op.getOrDefault("hilos", String.valueOf(cfg.hilos())));
        int lote = Integer.parseInt(op.getOrDefault("lote", String.valueOf(cfg.lote())));
        Path topologia = Path.of(op.getOrDefault("topologia", cfg.carpetaTopologia().toString()));

        Random azar = new Random(cfg.semilla());
        List<DispositivoSimulado> dispositivos = CargadorTopologia.cargar(topologia, cfg.maxTransformadores(),
                cfg.incluirMacromedidores(), cfg.intervaloLecturaS(), azar);
        long macros = dispositivos.stream().filter(DispositivoSimulado::esMacromedidor).count();

        double tasa;
        int duracionS;
        if (modo.equals("rafaga")) {
            tasa = Double.parseDouble(op.getOrDefault("tasa", String.valueOf(cfg.rafagaDatagramasPorSegundo())));
            duracionS = Integer.parseInt(op.getOrDefault("duracion", String.valueOf(cfg.rafagaDuracionS())));
        } else if (modo.equals("nominal")) {
            tasa = Double.parseDouble(op.getOrDefault("tasa",
                    String.valueOf(dispositivos.size() * 1000.0 / cfg.intervaloMs())));
            duracionS = Integer.parseInt(op.getOrDefault("duracion", String.valueOf(cfg.duracionS())));
        } else {
            throw new IllegalArgumentException("Modo desconocido: " + modo + " (nominal o rafaga)");
        }

        Map<ConfiguracionSimulador.Evento, Integer> forzar = new HashMap<>(cfg.forzar());
        if (op.containsKey("forzar-last-gasp")) {
            forzar.put(ConfiguracionSimulador.Evento.LAST_GASP, Integer.parseInt(op.get("forzar-last-gasp")));
        }
        if (op.containsKey("forzar-tamper")) {
            forzar.put(ConfiguracionSimulador.Evento.TAMPER, Integer.parseInt(op.get("forzar-tamper")));
        }

        String sello = target + "-" + modo + "-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        log("Destino %s (%s) | modo %s | %d dispositivos (%d macromedidores) | %d hilos | lote %d | %.1f datagramas/s"
                + " | %d s", target, endpoint, modo, dispositivos.size(), macros, hilos, lote, tasa, duracionS);

        InitializationData init = new InitializationData();
        init.properties = Util.createProperties();
        cfg.propiedadesIce().forEach(init.properties::setProperty);

        try (Communicator com = Util.initialize(init);
                MetricasSimulador metricas = new MetricasSimulador(cfg.directorioMetricas(), sello)) {
            IRecepcionDatagramasPrx destino = IRecepcionDatagramasPrx.checkedCast(com.stringToProxy(endpoint))
                    .ice_invocationTimeout(cfg.timeoutAckMs());
            if (destino == null) {
                throw new IllegalStateException("El objeto " + endpoint + " no implementa IRecepcionDatagramas");
            }
            long inicioMs = System.currentTimeMillis();
            SelectorEventos selector = new SelectorEventos(cfg.probabilidades(), forzar, inicioMs, duracionS * 1000L, azar);
            GeneradorCarga generador = new GeneradorCarga(destino, dispositivos, selector, metricas,
                    new GeneradorCarga.Parametros(hilos, lote, tasa, duracionS * 1000L, cfg.reintentosCriticos(),
                            cfg.esperaInicialMs(), cfg.esperaMaximaMs(), cfg.semilla()));

            ScheduledExecutorService reloj = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "reporte");
                t.setDaemon(true);
                return t;
            });
            long[] previo = {0};
            reloj.scheduleAtFixedRate(() -> {
                long conf = metricas.confirmados();
                log("enviados %d | confirmados %d (%.1f/s) | rechazados %d | perdidos %d | reintentos %d | criticos %d/%d",
                        metricas.enviados.sum(), conf, (conf - previo[0]) / (double) cfg.intervaloReporteS(),
                        metricas.rechazados.sum(), metricas.perdidos.sum(), metricas.reintentos.sum(),
                        metricas.criticosConfirmados.sum(), metricas.criticosEnviados.sum());
                previo[0] = conf;
            }, cfg.intervaloReporteS(), cfg.intervaloReporteS(), TimeUnit.SECONDS);

            long t0 = System.nanoTime();
            generador.ejecutar(inicioMs);
            double segundos = (System.nanoTime() - t0) / 1e9;
            reloj.shutdownNow();

            Map<String, Object> contexto = new LinkedHashMap<>();
            contexto.put("target", target);
            contexto.put("modo", modo);
            contexto.put("dispositivos", dispositivos.size());
            contexto.put("hilos", hilos);
            contexto.put("lote", lote);
            contexto.put("tasa_objetivo_dps", String.format(Locale.ROOT, "%.1f", tasa));
            metricas.escribirResumen(contexto, segundos);

            Map<String, Long> p = metricas.percentiles();
            long env = metricas.enviados.sum();
            log("FIN %.1f s | enviados %d | aceptados %d | duplicados %d | rechazados %d | perdidos %d", segundos, env,
                    metricas.aceptados.sum(), metricas.duplicados.sum(), metricas.rechazados.sum(),
                    metricas.perdidos.sum());
            log("throughput %.1f datagramas/s | success rate %.4f | missing rate %.4f | criticos confirmados %d de %d",
                    metricas.confirmados() / segundos, env == 0 ? 0 : (double) metricas.confirmados() / env,
                    env == 0 ? 0 : (double) metricas.perdidos.sum() / env, metricas.criticosConfirmados.sum(),
                    metricas.criticosEnviados.sum());
            log("latencia por llamada (us): p50 %d | p95 %d | p99 %d | max %d", p.get("p50"), p.get("p95"),
                    p.get("p99"), p.get("max"));
            log("Resultados en %s (simulador-resumen.csv y simulador-llamadas-%s.csv)", cfg.directorioMetricas(), sello);
        }
    }

    private static Map<String, String> opciones(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) {
                throw new IllegalArgumentException("Argumento inesperado: " + args[i]);
            }
            String clave = args[i].substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                m.put(clave, args[++i]);
            } else {
                m.put(clave, "true");
            }
        }
        return m;
    }

    private static void log(String formato, Object... args) {
        System.out.println("[" + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "] "
                + String.format(formato, args));
    }
}
