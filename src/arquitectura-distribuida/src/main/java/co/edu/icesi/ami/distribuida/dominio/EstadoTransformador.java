package co.edu.icesi.ami.distribuida.dominio;

import java.time.Instant;

/** Fotografia inmutable del estado de un transformador. */
public record EstadoTransformador(
        String transformerId,
        String circuitId,
        Instant ultimoTimestamp,
        double ultimoVoltaje,
        double ultimaPotenciaKw,
        CodigoEvento ultimoEvento,
        long lecturas,
        int alarmasAbiertas,
        EstadoOperativo estado) {

    public static EstadoTransformador inicial(String transformerId, String circuitId) {
        return new EstadoTransformador(transformerId, circuitId, null, 0, 0, null, 0, 0, EstadoOperativo.SIN_DATOS);
    }

    /** Aplica una lectura nueva. Si llega atrasada (reintento) solo suma el contador y las alarmas. */
    public EstadoTransformador conLectura(Lectura l, int alarmasNuevas) {
        boolean esMasReciente = ultimoTimestamp == null || !l.timestamp().isBefore(ultimoTimestamp);
        Instant ts = esMasReciente ? l.timestamp() : ultimoTimestamp;
        double v = esMasReciente ? l.voltajeRms() : ultimoVoltaje;
        double p = esMasReciente ? l.potenciaKw() : ultimaPotenciaKw;
        CodigoEvento ev = esMasReciente ? l.evento() : ultimoEvento;
        int abiertas = alarmasAbiertas + alarmasNuevas;
        return new EstadoTransformador(transformerId, circuitId, ts, v, p, ev, lecturas + 1, abiertas,
                calcularEstado(abiertas, ev));
    }

    /** Aplica el cierre (delta negativo) o la apertura de alarmas desde la consola. */
    public EstadoTransformador conCambioAlarmas(int delta) {
        int abiertas = Math.max(0, alarmasAbiertas + delta);
        return new EstadoTransformador(transformerId, circuitId, ultimoTimestamp, ultimoVoltaje, ultimaPotenciaKw,
                ultimoEvento, lecturas, abiertas,
                lecturas == 0 && abiertas == 0 ? EstadoOperativo.SIN_DATOS : calcularEstado(abiertas, ultimoEvento));
    }

    static EstadoOperativo calcularEstado(int alarmasAbiertas, CodigoEvento ultimoEvento) {
        if (alarmasAbiertas > 0) {
            return EstadoOperativo.CRITICO;
        }
        if (ultimoEvento != null && ultimoEvento.esAnomalia()) {
            return EstadoOperativo.ALERTA;
        }
        return EstadoOperativo.NORMAL;
    }
}
