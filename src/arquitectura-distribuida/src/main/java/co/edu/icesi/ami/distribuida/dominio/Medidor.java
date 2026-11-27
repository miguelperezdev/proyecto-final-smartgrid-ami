package co.edu.icesi.ami.distribuida.dominio;

/**
 * Medidor de cliente o macromedidor de transformador.
 * Los dos se guardan juntos para que todo meter_id de la telemetria exista,
 * pero solo los de clientes suman energia registrada.
 */
public record Medidor(
        String meterId,
        String transformerId,
        String tipoUsuario,
        Integer estrato,
        double latitud,
        double longitud,
        boolean esMacromedidor) {

    public static final String PREFIJO_MACRO = "MACRO-";
    public static final String TIPO_MACRO = "MACROMEDIDOR";

    public static boolean esIdentificadorMacro(String meterId) {
        return meterId.startsWith(PREFIJO_MACRO);
    }
}
