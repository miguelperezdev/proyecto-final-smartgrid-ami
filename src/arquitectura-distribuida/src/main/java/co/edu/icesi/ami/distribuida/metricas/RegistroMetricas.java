package co.edu.icesi.ami.distribuida.metricas;

import co.edu.icesi.ami.distribuida.util.Log;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

/**
 * Metricas de la ingesta en el servidor.
 *
 * <ul>
 * <li>{@code <prefijo>-datagramas-*.csv}: una fila por datagrama con el tiempo de procesamiento (llegada a COMMIT).</li>
 * <li>{@code <prefijo>-resumen-*.csv}: una fila por intervalo con throughput y contadores.</li>
 * </ul>
 * Los percentiles se calculan despues con Python sobre el archivo crudo.
 */
public final class RegistroMetricas implements AutoCloseable {

    public enum Resultado { ACEPTADO, DUPLICADO, RECHAZADO, ERROR }

    private final Map<Resultado, LongAdder> totales = new LinkedHashMap<>();
    private final Map<Resultado, AtomicLong> intervalo = new LinkedHashMap<>();
    private final LongAdder sumaMicrosIntervalo = new LongAdder();
    private final LongAccumulator maxMicrosIntervalo = new LongAccumulator(Long::max, 0);
    private final Instant inicio = Instant.now();
    private final BufferedWriter crudo;
    private final BufferedWriter resumen;
    private final ScheduledExecutorService reloj;
    private final int intervaloS;
    private volatile String ultimaLinea = "";

    public RegistroMetricas(Path directorio, String prefijo, int intervaloS, boolean registrarCadaDatagrama)
            throws IOException {
        for (Resultado r : Resultado.values()) {
            totales.put(r, new LongAdder());
            intervalo.put(r, new AtomicLong());
        }
        this.intervaloS = intervaloS;
        Files.createDirectories(directorio);
        String sello = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        if (registrarCadaDatagrama) {
            crudo = Files.newBufferedWriter(directorio.resolve(prefijo + "-datagramas-" + sello + ".csv"),
                    StandardCharsets.UTF_8);
            crudo.write("recibido_ms,meter_id,evento,resultado,procesamiento_us\n");
        } else {
            crudo = null;
        }
        resumen = Files.newBufferedWriter(directorio.resolve(prefijo + "-resumen-" + sello + ".csv"),
                StandardCharsets.UTF_8);
        resumen.write("instante,segundos,aceptados,duplicados,rechazados,errores,throughput_dps,"
                + "promedio_us,max_us,total_aceptados,total_duplicados,total_rechazados,total_errores\n");
        resumen.flush();
        reloj = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "metricas");
            t.setDaemon(true);
            return t;
        });
        reloj.scheduleAtFixedRate(this::cerrarIntervalo, intervaloS, intervaloS, TimeUnit.SECONDS);
    }

    public void registrar(long recibidoMs, String meterId, String evento, Resultado resultado, long nanos) {
        long micros = nanos / 1000;
        totales.get(resultado).increment();
        intervalo.get(resultado).incrementAndGet();
        sumaMicrosIntervalo.add(micros);
        maxMicrosIntervalo.accumulate(micros);
        if (crudo != null) {
            synchronized (crudo) {
                try {
                    crudo.write(recibidoMs + "," + meterId + "," + evento + "," + resultado + "," + micros + "\n");
                } catch (IOException e) {
                    Log.error("No se pudo escribir la metrica: %s", e.getMessage());
                }
            }
        }
    }

    private void cerrarIntervalo() {
        long a = intervalo.get(Resultado.ACEPTADO).getAndSet(0);
        long d = intervalo.get(Resultado.DUPLICADO).getAndSet(0);
        long r = intervalo.get(Resultado.RECHAZADO).getAndSet(0);
        long e = intervalo.get(Resultado.ERROR).getAndSet(0);
        long suma = sumaMicrosIntervalo.sumThenReset();
        long max = maxMicrosIntervalo.getThenReset();
        long n = a + d + r + e;
        double throughput = (double) (a + d) / intervaloS;
        long promedio = n == 0 ? 0 : suma / n;
        long segundos = java.time.Duration.between(inicio, Instant.now()).toSeconds();
        String linea = String.format(java.util.Locale.ROOT, "%s,%d,%d,%d,%d,%d,%.1f,%d,%d,%d,%d,%d,%d",
                Instant.now(), segundos, a, d, r, e, throughput, promedio, max,
                total(Resultado.ACEPTADO), total(Resultado.DUPLICADO), total(Resultado.RECHAZADO),
                total(Resultado.ERROR));
        ultimaLinea = linea;
        try {
            resumen.write(linea + "\n");
            resumen.flush();
            if (crudo != null) {
                synchronized (crudo) {
                    crudo.flush();
                }
            }
        } catch (IOException ex) {
            Log.error("No se pudo escribir el resumen de metricas: %s", ex.getMessage());
        }
        if (n > 0) {
            Log.info("Ingesta: %.1f datagramas/s | aceptados %d, duplicados %d, rechazados %d, errores %d | "
                    + "promedio %d us, max %d us", throughput, a, d, r, e, promedio, max);
        }
    }

    public long total(Resultado r) {
        return totales.get(r).sum();
    }

    public Map<String, Object> fotografia() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("inicio", inicio);
        totales.forEach((k, v) -> m.put(k.name().toLowerCase(), v.sum()));
        m.put("ultimoIntervalo", ultimaLinea);
        return m;
    }

    @Override
    public void close() {
        reloj.shutdownNow();
        cerrarIntervalo();
        try {
            if (crudo != null) {
                synchronized (crudo) {
                    crudo.close();
                }
            }
            resumen.close();
        } catch (IOException e) {
            Log.error("Error al cerrar metricas: %s", e.getMessage());
        }
    }
}
