package co.edu.icesi.ami.simulador.metricas;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Metricas del lado del emisor: latencia de extremo a extremo (envio -> ACK), throughput, success rate
 * y missing rate. Escribe una fila por llamada y una fila de resumen por corrida.
 */
public final class MetricasSimulador implements AutoCloseable {

    public final LongAdder enviados = new LongAdder();
    public final LongAdder aceptados = new LongAdder();
    public final LongAdder duplicados = new LongAdder();
    public final LongAdder rechazados = new LongAdder();
    public final LongAdder perdidos = new LongAdder();
    public final LongAdder reintentos = new LongAdder();
    public final LongAdder llamadasFallidas = new LongAdder();
    public final LongAdder criticosEnviados = new LongAdder();
    public final LongAdder criticosConfirmados = new LongAdder();
    /** Datagramas generados por las terminales de campo (ya incluidos en enviados). */
    public final LongAdder reportesCampo = new LongAdder();

    /** Pendientes de corridas anteriores confirmados al arrancar, y los que quedan sin ACK al terminar. */
    public volatile int reenviados;
    public volatile int pendientesEmisor;
    public volatile boolean persistenciaEmisor;
    private final java.util.List<Long> persistenciaUs = new java.util.ArrayList<>();

    /** Tiempo de un guardado en el emisor (solo lotes con eventos criticos). */
    public synchronized void persistencia(long micros) {
        persistenciaUs.add(micros);
    }

    public synchronized long[] tiemposPersistencia() {
        long[] v = persistenciaUs.stream().mapToLong(Long::longValue).sorted().toArray();
        return v.length == 0 ? new long[] {0, 0} : new long[] {percentil(v, 0.50), v[v.length - 1]};
    }

    private long[] latenciasUs = new long[1 << 16];
    private int cantidad;
    private final BufferedWriter crudo;
    private final Path directorio;
    private final String sello;

    public MetricasSimulador(Path directorio, String sello) throws IOException {
        this.directorio = directorio;
        this.sello = sello;
        Files.createDirectories(directorio);
        crudo = Files.newBufferedWriter(directorio.resolve("simulador-llamadas-" + sello + ".csv"),
                StandardCharsets.UTF_8);
        crudo.write("inicio_ms,tamano_lote,latencia_us,resultado\n");
    }

    public synchronized void llamada(long inicioMs, int tamano, long latenciaUs, String resultado) {
        if (cantidad == latenciasUs.length) {
            latenciasUs = Arrays.copyOf(latenciasUs, cantidad * 2);
        }
        if (resultado.equals("ok")) {
            latenciasUs[cantidad++] = latenciaUs;
        }
        try {
            crudo.write(inicioMs + "," + tamano + "," + latenciaUs + "," + resultado + "\n");
        } catch (IOException e) {
            System.err.println("No se pudo escribir la metrica: " + e.getMessage());
        }
    }

    /** Percentiles de latencia en microsegundos de las llamadas exitosas. */
    public synchronized Map<String, Long> percentiles() {
        long[] copia = Arrays.copyOf(latenciasUs, cantidad);
        Arrays.sort(copia);
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("p50", percentil(copia, 0.50));
        m.put("p95", percentil(copia, 0.95));
        m.put("p99", percentil(copia, 0.99));
        m.put("max", copia.length == 0 ? 0 : copia[copia.length - 1]);
        return m;
    }

    private static long percentil(long[] ordenado, double p) {
        if (ordenado.length == 0) {
            return 0;
        }
        int i = (int) Math.ceil(p * ordenado.length) - 1;
        return ordenado[Math.max(0, Math.min(i, ordenado.length - 1))];
    }

    public long confirmados() {
        return aceptados.sum() + duplicados.sum();
    }

    /** Agrega una fila a resultados/simulador-resumen.csv. */
    public void escribirResumen(Map<String, Object> contexto, double segundos) throws IOException {
        Path archivo = directorio.resolve("simulador-resumen.csv");
        boolean nuevo = !Files.exists(archivo);
        Map<String, Long> p = percentiles();
        long env = enviados.sum();
        Map<String, Object> fila = new LinkedHashMap<>();
        fila.put("sello", sello);
        fila.put("instante", Instant.now());
        fila.putAll(contexto);
        fila.put("segundos", String.format(Locale.ROOT, "%.1f", segundos));
        fila.put("enviados", env);
        fila.put("aceptados", aceptados.sum());
        fila.put("duplicados", duplicados.sum());
        fila.put("rechazados", rechazados.sum());
        fila.put("perdidos", perdidos.sum());
        fila.put("reintentos", reintentos.sum());
        fila.put("criticos_enviados", criticosEnviados.sum());
        fila.put("criticos_confirmados", criticosConfirmados.sum());
        fila.put("throughput_dps", String.format(Locale.ROOT, "%.1f", confirmados() / Math.max(segundos, 0.001)));
        fila.put("success_rate", String.format(Locale.ROOT, "%.5f", env == 0 ? 0 : (double) confirmados() / env));
        fila.put("missing_rate", String.format(Locale.ROOT, "%.5f", env == 0 ? 0 : (double) perdidos.sum() / env));
        fila.put("p50_us", p.get("p50"));
        fila.put("p95_us", p.get("p95"));
        fila.put("p99_us", p.get("p99"));
        fila.put("max_us", p.get("max"));
        long[] persistir = tiemposPersistencia();
        fila.put("persistencia_emisor", persistenciaEmisor);
        fila.put("persistir_p50_us", persistir[0]);
        fila.put("persistir_max_us", persistir[1]);
        fila.put("reenviados", reenviados);
        fila.put("criticos_pendientes_emisor", pendientesEmisor);
        String cabecera = String.join(",", fila.keySet());
        if (!nuevo) {
            // Un resumen con otras columnas se aparta para no mezclar filas que no corresponden a la cabecera.
            String anterior;
            try (var lineas = Files.lines(archivo, StandardCharsets.UTF_8)) {
                anterior = lineas.findFirst().orElse("");
            }
            if (!anterior.equals(cabecera)) {
                Files.move(archivo, directorio.resolve("simulador-resumen-anterior-" + sello + ".csv"));
                nuevo = true;
            }
        }
        try (BufferedWriter w = Files.newBufferedWriter(archivo, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND)) {
            if (nuevo) {
                w.write(cabecera + "\n");
            }
            w.write(String.join(",", fila.values().stream().map(String::valueOf).toList()) + "\n");
        }
    }

    @Override
    public synchronized void close() throws IOException {
        crudo.close();
    }
}
