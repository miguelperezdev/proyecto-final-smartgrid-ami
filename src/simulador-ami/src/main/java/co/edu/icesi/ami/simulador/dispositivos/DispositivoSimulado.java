package co.edu.icesi.ami.simulador.dispositivos;

import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.simulador.config.ConfiguracionSimulador.Evento;
import java.util.Random;

/**
 * Medidor o macromedidor simulado. Mantiene su energia acumulada para que las lecturas sean coherentes.
 * Lo usa su hilo productor y, de vez en cuando, una terminal de campo que lo visita: por eso siguiente() es
 * sincronizado (energia acumulada y timestamp creciente no se pueden mezclar entre hilos).
 */
public final class DispositivoSimulado {

    private final String meterId;
    private final String transformerId;
    private final boolean macromedidor;
    private final double voltajeNominal;
    private final double potenciaBaseKw;
    private final double horasPorLectura;
    private double energiaKwh;
    private long ultimoTimestampMs;

    public DispositivoSimulado(String meterId, String transformerId, boolean macromedidor, double intervaloLecturaS,
            Random azar) {
        this.meterId = meterId;
        this.transformerId = transformerId;
        this.macromedidor = macromedidor;
        this.voltajeNominal = macromedidor ? 13200.0 : 120.0;
        this.potenciaBaseKw = macromedidor ? 30 + azar.nextDouble() * 40 : 0.2 + azar.nextDouble() * 1.8;
        this.horasPorLectura = intervaloLecturaS / 3600.0;
        this.energiaKwh = macromedidor ? 50_000 + azar.nextDouble() * 50_000 : 1_000 + azar.nextDouble() * 9_000;
    }

    public String meterId() {
        return meterId;
    }

    public boolean esMacromedidor() {
        return macromedidor;
    }

    /** Los macromedidores solo emiten NORMAL u OVERLOAD (tabla de dispositivos del README del simulador). */
    public boolean admite(Evento e) {
        return !macromedidor || e == Evento.NORMAL || e == Evento.OVERLOAD;
    }

    /**
     * Genera la siguiente lectura. El timestamp es la hora real de envio, estrictamente creciente por dispositivo:
     * dos corridas distintas nunca repiten la clave (meter_id, timestamp), y un reintento conserva la suya.
     */
    public synchronized Datagrama siguiente(Evento evento, long ahoraMs, Random azar) {
        long ts = Math.max(ahoraMs, ultimoTimestampMs + 1);
        ultimoTimestampMs = ts;
        double voltaje = voltajeNominal * (1 + azar.nextGaussian() * 0.01);
        double potencia = potenciaBaseKw * (0.8 + azar.nextDouble() * 0.4);
        switch (evento) {
            case VOLTAGE_DIP -> voltaje = voltajeNominal * (0.6 + azar.nextDouble() * 0.2);
            case OVERLOAD -> potencia = potenciaBaseKw * (2.5 + azar.nextDouble());
            case LAST_GASP -> {
                voltaje = 0;
                potencia = 0;
            }
            default -> {
                // NORMAL y TAMPER usan valores nominales
            }
        }
        energiaKwh += potencia * horasPorLectura;
        return new Datagrama(meterId, transformerId, ts, redondear(voltaje, 2), redondear(potencia, 4),
                redondear(energiaKwh, 4), aContrato(evento));
    }

    public static CodigoEvento aContrato(Evento e) {
        return switch (e) {
            case NORMAL -> CodigoEvento.Normal;
            case VOLTAGE_DIP -> CodigoEvento.VoltageDip;
            case OVERLOAD -> CodigoEvento.Overload;
            case LAST_GASP -> CodigoEvento.LastGasp;
            case TAMPER -> CodigoEvento.Tamper;
        };
    }

    private static double redondear(double v, int decimales) {
        double f = Math.pow(10, decimales);
        return Math.round(v * f) / f;
    }
}
