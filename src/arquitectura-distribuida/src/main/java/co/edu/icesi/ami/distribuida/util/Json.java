package co.edu.icesi.ami.distribuida.util;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.StringJoiner;

/** Serializador JSON minimo para la consola. Evita una dependencia solo para unas pocas respuestas. */
public final class Json {

    /** Fragmento que ya es JSON y se inserta tal cual. */
    public record Crudo(String json) {
    }

    private Json() {
    }

    /** Construye un objeto a partir de pares clave, valor. */
    public static Crudo objeto(Object... clavesYValores) {
        if (clavesYValores.length % 2 != 0) {
            throw new IllegalArgumentException("Se esperan pares clave, valor");
        }
        StringJoiner sj = new StringJoiner(",", "{", "}");
        for (int i = 0; i < clavesYValores.length; i += 2) {
            sj.add(texto(String.valueOf(clavesYValores[i])) + ":" + valor(clavesYValores[i + 1]));
        }
        return new Crudo(sj.toString());
    }

    public static Crudo arreglo(Collection<?> elementos) {
        StringJoiner sj = new StringJoiner(",", "[", "]");
        for (Object e : elementos) {
            sj.add(valor(e));
        }
        return new Crudo(sj.toString());
    }

    public static String valor(Object v) {
        if (v == null) {
            return "null";
        }
        if (v instanceof Crudo c) {
            return c.json();
        }
        if (v instanceof Double d) {
            return d.isNaN() || d.isInfinite() ? "null" : String.valueOf(d);
        }
        if (v instanceof Float f) {
            return f.isNaN() || f.isInfinite() ? "null" : String.valueOf(f);
        }
        if (v instanceof Number || v instanceof Boolean) {
            return String.valueOf(v);
        }
        if (v instanceof Instant i) {
            return texto(i.toString());
        }
        if (v instanceof Collection<?> c) {
            return arreglo(c).json();
        }
        if (v instanceof Map<?, ?> m) {
            StringJoiner sj = new StringJoiner(",", "{", "}");
            m.forEach((k, x) -> sj.add(texto(String.valueOf(k)) + ":" + valor(x)));
            return sj.toString();
        }
        return texto(String.valueOf(v));
    }

    public static String texto(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
