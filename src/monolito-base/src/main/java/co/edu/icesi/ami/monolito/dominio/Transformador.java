package co.edu.icesi.ami.monolito.dominio;

/** Transformador de distribucion con su macromedidor (energia inyectada). */
public record Transformador(
        String transformerId,
        String circuitId,
        String macromedidorId,
        double capacidadKva,
        double latitud,
        double longitud,
        String barrio) {
}
