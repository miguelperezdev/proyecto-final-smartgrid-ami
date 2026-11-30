package co.edu.icesi.ami.distribuida.dominio;

import java.time.Instant;

/** Alarma generada por un evento critico. */
public record Alarma(
        long id,
        String meterId,
        String transformerId,
        String circuitId,
        Instant timestamp,
        CodigoEvento evento,
        EstadoAlarma estado,
        Instant abiertaEn,
        Instant cerradaEn) {
}
