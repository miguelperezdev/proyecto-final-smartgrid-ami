package co.edu.icesi.ami.monolito.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;

/**
 * Configuracion del monolito leida de config/application.yaml.
 * Las credenciales de la base de datos se pueden sobrescribir con AMI_DB_URL, AMI_DB_USUARIO y AMI_DB_CLAVE.
 */
public record Configuracion(
        String implementacion,
        ZoneId zonaHoraria,
        Ingesta ingesta,
        Map<String, String> propiedadesIce,
        Consola consola,
        BaseDatos baseDatos,
        Analitica analitica,
        Perdidas perdidas,
        Metricas metricas,
        Importacion importacion) {

    public record Ingesta(String adaptador, String endpoints, String identidad, double voltajeMax, double potenciaMaxKw) {
    }

    public record Consola(String host, int puerto, int pollingMs, int hilos) {
    }

    public record BaseDatos(String url, String usuario, String clave) {
    }

    public record Analitica(int fetchSize, String estrategia) {
    }

    public record Perdidas(double umbralCriticoPct, double toleranciaValidacionPct) {
    }

    public record Metricas(Path directorio, int intervaloReporteS, boolean registrarCadaDatagrama) {
    }

    public record Importacion(Path directorioTemporal, String memoriaDuckdb, int bufferCopyKb) {
    }

    public static Configuracion cargar(Path archivo) throws IOException {
        try (InputStream in = Files.newInputStream(archivo)) {
            Map<String, Object> raiz = new Yaml().load(in);
            return desdeMapa(raiz == null ? Map.of() : raiz, System.getenv());
        }
    }

    static Configuracion desdeMapa(Map<String, Object> raiz, Map<String, String> entorno) {
        Nodo r = new Nodo(raiz, "");
        Nodo ing = r.hijo("ingesta");
        Nodo con = r.hijo("consola");
        Nodo bd = r.hijo("base_datos");
        Nodo ana = r.hijo("analitica");
        Nodo per = r.hijo("perdidas");
        Nodo met = r.hijo("metricas");
        Nodo imp = r.hijo("importacion");

        Map<String, String> ice = new LinkedHashMap<>();
        Object nodoIce = raiz.get("ice");
        if (nodoIce instanceof Map<?, ?> m) {
            m.forEach((k, v) -> ice.put(String.valueOf(k), String.valueOf(v)));
        }

        return new Configuracion(
                r.hijo("aplicacion").texto("implementacion", "monolito"),
                ZoneId.of(r.hijo("datos").texto("zona_horaria", "America/Bogota")),
                new Ingesta(
                        ing.texto("adaptador", "RecepcionAMI"),
                        ing.texto("endpoints", "tcp -h 0.0.0.0 -p 9000"),
                        ing.texto("identidad", "IRecepcionDatagramas"),
                        ing.hijo("validacion").decimal("voltaje_max", 50000.0),
                        ing.hijo("validacion").decimal("potencia_max_kw", 100000.0)),
                ice,
                new Consola(
                        con.texto("host", "0.0.0.0"),
                        con.entero("puerto", 8080),
                        con.entero("polling_ms", 5000),
                        con.entero("hilos", 4)),
                new BaseDatos(
                        entorno.getOrDefault("AMI_DB_URL", bd.texto("url", "jdbc:postgresql://localhost:5432/ami_monolito")),
                        entorno.getOrDefault("AMI_DB_USUARIO", bd.texto("usuario", "ami")),
                        entorno.getOrDefault("AMI_DB_CLAVE", bd.texto("clave", "ami"))),
                new Analitica(
                        ana.entero("fetch_size", 10000),
                        ana.texto("estrategia", "umbral")),
                new Perdidas(
                        per.decimal("umbral_critico_pct", 8.0),
                        per.decimal("tolerancia_validacion_pct", 0.01)),
                new Metricas(
                        Path.of(met.texto("directorio", "resultados")),
                        met.entero("intervalo_reporte_s", 5),
                        met.booleano("registrar_cada_datagrama", true)),
                new Importacion(
                        Path.of(imp.texto("directorio_temporal", "tmp/duckdb")),
                        imp.texto("memoria_duckdb", "2GB"),
                        imp.entero("buffer_copy_kb", 1024)));
    }

    /** Acceso tipado a una seccion del YAML con valores por defecto. */
    private record Nodo(Map<String, Object> datos, String ruta) {

        Nodo hijo(String clave) {
            Object v = datos.get(clave);
            if (v instanceof Map<?, ?> m) {
                @SuppressWarnings("unchecked")
                Map<String, Object> mm = (Map<String, Object>) m;
                return new Nodo(mm, ruta + clave + ".");
            }
            return new Nodo(Map.of(), ruta + clave + ".");
        }

        String texto(String clave, String defecto) {
            Object v = datos.get(clave);
            return v == null ? defecto : String.valueOf(v);
        }

        int entero(String clave, int defecto) {
            Object v = datos.get(clave);
            return v == null ? defecto : Integer.parseInt(String.valueOf(v));
        }

        double decimal(String clave, double defecto) {
            Object v = datos.get(clave);
            return v == null ? defecto : Double.parseDouble(String.valueOf(v));
        }

        boolean booleano(String clave, boolean defecto) {
            Object v = datos.get(clave);
            return v == null ? defecto : Boolean.parseBoolean(String.valueOf(v));
        }
    }
}
