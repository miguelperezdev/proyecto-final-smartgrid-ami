package co.edu.icesi.ami.distribuida.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;

/**
 * Configuracion de la arquitectura distribuida leida de un YAML (config/arquitectura.yaml).
 *
 * Se accede con rutas separadas por puntos, por ejemplo {@code almacenamiento.series.url}. Cualquier valor se
 * puede sobrescribir con una variable de entorno {@code AMI_<RUTA>} en mayusculas y con guiones bajos, por ejemplo
 * {@code AMI_ALMACENAMIENTO_SERIES_URL}. Asi cada PC de la U ajusta hosts y claves sin editar el archivo.
 */
public final class Configuracion {

    private final Map<String, Object> raiz;
    private final Map<String, String> entorno;

    public Configuracion(Map<String, Object> raiz, Map<String, String> entorno) {
        this.raiz = raiz == null ? Map.of() : raiz;
        this.entorno = entorno;
    }

    public static Configuracion cargar(Path archivo) throws IOException {
        try (InputStream in = Files.newInputStream(archivo)) {
            Map<String, Object> datos = new Yaml().load(in);
            return new Configuracion(datos, System.getenv());
        }
    }

    private Object valor(String ruta) {
        String clave = "AMI_" + ruta.toUpperCase().replace('.', '_');
        String env = entorno.get(clave);
        if (env != null && !env.isBlank()) {
            return env;
        }
        Object actual = raiz;
        for (String parte : ruta.split("\\.")) {
            if (actual instanceof Map<?, ?> m) {
                actual = m.get(parte);
            } else {
                return null;
            }
        }
        return actual;
    }

    public boolean existe(String ruta) {
        return valor(ruta) != null;
    }

    public String texto(String ruta, String defecto) {
        Object v = valor(ruta);
        return v == null ? defecto : String.valueOf(v);
    }

    public String requerido(String ruta) {
        Object v = valor(ruta);
        if (v == null) {
            throw new IllegalStateException("Falta " + ruta + " en la configuracion");
        }
        return String.valueOf(v);
    }

    public int entero(String ruta, int defecto) {
        Object v = valor(ruta);
        return v == null ? defecto : Integer.parseInt(String.valueOf(v).trim());
    }

    public long largo(String ruta, long defecto) {
        Object v = valor(ruta);
        return v == null ? defecto : Long.parseLong(String.valueOf(v).trim());
    }

    public double decimal(String ruta, double defecto) {
        Object v = valor(ruta);
        return v == null ? defecto : Double.parseDouble(String.valueOf(v).trim());
    }

    public boolean booleano(String ruta, boolean defecto) {
        Object v = valor(ruta);
        return v == null ? defecto : Boolean.parseBoolean(String.valueOf(v).trim());
    }

    public Path ruta(String ruta, String defecto) {
        return Path.of(texto(ruta, defecto));
    }

    public List<String> lista(String ruta) {
        Object v = valor(ruta);
        List<String> lista = new ArrayList<>();
        if (v instanceof List<?> l) {
            l.forEach(x -> lista.add(String.valueOf(x)));
        } else if (v != null) {
            for (String s : String.valueOf(v).split(",")) {
                if (!s.isBlank()) {
                    lista.add(s.trim());
                }
            }
        }
        return lista;
    }

    /** Lista de objetos YAML (por ejemplo, los usuarios). */
    public List<Configuracion> objetos(String ruta) {
        Object v = valor(ruta);
        List<Configuracion> lista = new ArrayList<>();
        if (v instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map<?, ?> m) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> mm = (Map<String, Object>) m;
                    lista.add(new Configuracion(mm, Map.of()));
                }
            }
        }
        return lista;
    }

    public ZoneId zonaHoraria() {
        return ZoneId.of(texto("datos.zona_horaria", "America/Bogota"));
    }

    /** Propiedades de Ice: seccion global {@code ice} y, encima, la seccion {@code <seccion>.ice}. */
    public Map<String, String> propiedadesIce(String seccion) {
        Map<String, String> resultado = new LinkedHashMap<>();
        agregarMapa(resultado, "ice");
        if (seccion != null) {
            agregarMapa(resultado, seccion + ".ice");
        }
        return resultado;
    }

    private void agregarMapa(Map<String, String> destino, String ruta) {
        Object v = valor(ruta);
        if (v instanceof Map<?, ?> m) {
            m.forEach((k, x) -> destino.put(String.valueOf(k), String.valueOf(x)));
        }
    }
}
