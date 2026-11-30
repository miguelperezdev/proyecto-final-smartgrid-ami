package co.edu.icesi.ami.simulador.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;

/** Configuracion del simulador (config/simulacion.yaml). */
public record ConfiguracionSimulador(
        Map<String, String> objetivos,
        String objetivoPorDefecto,
        int timeoutAckMs,
        Path carpetaTopologia,
        int maxTransformadores,
        boolean incluirMacromedidores,
        int hilos,
        int lote,
        int intervaloMs,
        int intervaloLecturaS,
        int rafagaDatagramasPorSegundo,
        int rafagaDuracionS,
        Map<Evento, Double> probabilidades,
        Map<Evento, Integer> forzar,
        int reintentosCriticos,
        int esperaInicialMs,
        int esperaMaximaMs,
        int duracionS,
        long semilla,
        Path directorioMetricas,
        int intervaloReporteS,
        Map<String, String> propiedadesIce,
        boolean persistirCriticos,
        Path directorioEmisor,
        int maxRechazos,
        int terminales,
        int terminalesIntervaloMs,
        double terminalesProbabilidadTamper) {

    /** Eventos del contrato R12, con el nombre textual del contrato. */
    public enum Evento { NORMAL, VOLTAGE_DIP, OVERLOAD, LAST_GASP, TAMPER;

        public boolean esCritico() {
            return this == LAST_GASP || this == TAMPER;
        }
    }

    public static ConfiguracionSimulador cargar(Path archivo) throws IOException {
        try (InputStream in = Files.newInputStream(archivo)) {
            Map<String, Object> raiz = new Yaml().load(in);
            return desdeMapa(raiz == null ? Map.of() : raiz, archivo.toAbsolutePath().getParent());
        }
    }

    @SuppressWarnings("unchecked")
    static ConfiguracionSimulador desdeMapa(Map<String, Object> raiz, Path base) {
        Map<String, Object> obj = mapa(raiz.get("objetivos"));
        Map<String, String> objetivos = new LinkedHashMap<>();
        obj.forEach((k, v) -> objetivos.put(k, String.valueOf(v)));
        Map<String, Object> top = mapa(raiz.get("topologia"));
        Map<String, Object> dis = mapa(raiz.get("dispositivos"));
        Map<String, Object> tra = mapa(raiz.get("trafico"));
        Map<String, Object> raf = mapa(raiz.get("rafaga"));
        Map<String, Object> eve = mapa(raiz.get("eventos"));
        Map<String, Object> fia = mapa(raiz.get("fiabilidad"));
        Map<String, Object> met = mapa(raiz.get("metricas"));
        Map<String, Object> ter = mapa(raiz.get("terminales"));

        Map<Evento, Double> probabilidades = new EnumMap<>(Evento.class);
        mapa(eve.get("probabilidades")).forEach((k, v) ->
                probabilidades.put(Evento.valueOf(k), Double.parseDouble(String.valueOf(v))));
        Map<Evento, Integer> forzar = new EnumMap<>(Evento.class);
        mapa(eve.get("forzar")).forEach((k, v) -> forzar.put(Evento.valueOf(k), Integer.parseInt(String.valueOf(v))));

        Map<String, String> ice = new LinkedHashMap<>();
        mapa(raiz.get("ice")).forEach((k, v) -> ice.put(k, String.valueOf(v)));

        String carpeta = texto(top, "carpeta", "../../data/raw/muestra_ami/anual_16_transformadores");
        Path carpetaTopologia = Path.of(carpeta).isAbsolute() || base == null ? Path.of(carpeta)
                : base.getParent().resolve(carpeta).normalize();

        return new ConfiguracionSimulador(
                objetivos,
                texto(raiz, "objetivo_por_defecto", "monolith"),
                entero(raiz, "timeout_ack_ms", 2000),
                carpetaTopologia,
                entero(top, "max_transformadores", 0),
                Boolean.parseBoolean(texto(dis, "incluir_macromedidores", "true")),
                entero(tra, "hilos", 8),
                entero(tra, "lote", 1),
                entero(tra, "intervalo_ms", 1000),
                entero(tra, "intervalo_lectura_s", 30),
                entero(raf, "datagramas_por_segundo", 1000),
                entero(raf, "duracion_s", 60),
                probabilidades,
                forzar,
                entero(fia, "reintentos_criticos", 5),
                entero(fia, "espera_inicial_ms", 200),
                entero(fia, "espera_maxima_ms", 5000),
                entero(raiz, "duracion_s", 300),
                Long.parseLong(texto(raiz, "seed", "20260214")),
                Path.of(texto(met, "directorio", "resultados")),
                entero(met, "intervalo_reporte_s", 5),
                ice,
                Boolean.parseBoolean(texto(fia, "persistir_criticos", "true")),
                Path.of(texto(fia, "directorio_emisor", "datos/emisor")),
                entero(fia, "max_rechazos", 3),
                entero(ter, "cantidad", 0),
                entero(ter, "intervalo_ms", 5000),
                Double.parseDouble(texto(ter, "probabilidad_tamper", "0.2")));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapa(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static String texto(Map<String, Object> m, String k, String d) {
        Object v = m.get(k);
        return v == null ? d : String.valueOf(v);
    }

    private static int entero(Map<String, Object> m, String k, int d) {
        Object v = m.get(k);
        return v == null ? d : Integer.parseInt(String.valueOf(v));
    }
}
