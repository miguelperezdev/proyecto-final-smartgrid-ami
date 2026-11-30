package co.edu.icesi.ami.distribuida.config;

import java.util.HashMap;
import java.util.Map;

/** Argumentos de linea de comandos: un comando seguido de opciones --clave valor o banderas --clave. */
public final class Argumentos {

    private final String comando;
    private final Map<String, String> opciones;

    private Argumentos(String comando, Map<String, String> opciones) {
        this.comando = comando;
        this.opciones = opciones;
    }

    public static Argumentos interpretar(String[] args) {
        if (args.length == 0 || args[0].startsWith("--")) {
            return new Argumentos("ayuda", Map.of());
        }
        Map<String, String> opciones = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) {
                throw new IllegalArgumentException("Argumento inesperado: " + a);
            }
            String clave = a.substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                opciones.put(clave, args[++i]);
            } else {
                opciones.put(clave, "true");
            }
        }
        return new Argumentos(args[0], opciones);
    }

    public String comando() {
        return comando;
    }

    public String opcion(String clave, String defecto) {
        return opciones.getOrDefault(clave, defecto);
    }

    public String requerida(String clave) {
        String v = opciones.get(clave);
        if (v == null) {
            throw new IllegalArgumentException("Falta la opcion --" + clave);
        }
        return v;
    }

    public boolean bandera(String clave) {
        return Boolean.parseBoolean(opciones.getOrDefault(clave, "false"));
    }
}
