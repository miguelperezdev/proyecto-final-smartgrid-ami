package co.edu.icesi.ami.distribuida.dominio;

import java.time.Instant;
import java.util.Objects;

/** Lectura R12 de un medidor o macromedidor. */
public record Lectura(
        String meterId,
        String transformerId,
        Instant timestamp,
        double voltajeRms,
        double potenciaKw,
        double energiaKwh,
        CodigoEvento evento) {

    public Lectura {
        Objects.requireNonNull(meterId, "meterId");
        Objects.requireNonNull(transformerId, "transformerId");
        Objects.requireNonNull(timestamp, "timestamp");
        Objects.requireNonNull(evento, "evento");
    }
}
