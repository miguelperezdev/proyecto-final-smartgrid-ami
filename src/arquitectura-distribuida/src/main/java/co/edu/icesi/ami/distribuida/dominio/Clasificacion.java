package co.edu.icesi.ami.distribuida.dominio;

/** Clasificacion de un transformador o circuito en un mes. */
public enum Clasificacion {
    /** Perdidas tecnicas operativas. Equivale a "NORMAL (...)" de la referencia. */
    NORMAL,
    /** Perdidas no tecnicas. Equivale a "ALTO RIESGO (...)" de la referencia. */
    CRITICO;

    /** Traduce la categoria textual de balance_mensual_referencia.csv. */
    public static Clasificacion desdeReferencia(String texto) {
        String t = texto.trim().toUpperCase();
        if (t.startsWith("ALTO")) {
            return CRITICO;
        }
        if (t.startsWith("NORMAL")) {
            return NORMAL;
        }
        throw new IllegalArgumentException("Categoria de referencia desconocida: " + texto);
    }
}
