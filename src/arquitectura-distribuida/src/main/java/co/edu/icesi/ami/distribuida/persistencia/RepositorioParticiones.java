package co.edu.icesi.ami.distribuida.persistencia;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Particionado por mes de lectura_historica (AlmacenHistoricoParticionado).
 * Los limites se calculan en la zona del dataset (America/Bogota): un mes empieza a las 00:00 de Bogota.
 */
public final class RepositorioParticiones {

    private static final DateTimeFormatter LIMITE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ssxxx");

    private final ZoneId zona;

    public RepositorioParticiones(ZoneId zona) {
        this.zona = zona;
    }

    public static String nombreParticion(int anio, int mes) {
        return String.format("lectura_historica_%d_%02d", anio, mes);
    }

    /** Crea las 12 particiones mensuales del anio si faltan. */
    public void asegurarAnio(Connection c, int anio) throws SQLException {
        try (Statement st = c.createStatement()) {
            for (int mes = 1; mes <= 12; mes++) {
                ZonedDateTime desde = ZonedDateTime.of(anio, mes, 1, 0, 0, 0, 0, zona);
                ZonedDateTime hasta = desde.plusMonths(1);
                st.execute("CREATE TABLE IF NOT EXISTS " + nombreParticion(anio, mes)
                        + " PARTITION OF lectura_historica FOR VALUES FROM ('" + desde.format(LIMITE)
                        + "') TO ('" + hasta.format(LIMITE) + "')");
            }
        }
    }

    /** Limite inferior (inclusive) del mes en UTC; util para las consultas por rango. */
    public java.time.Instant inicioMes(int anio, int mes) {
        return ZonedDateTime.of(anio, mes, 1, 0, 0, 0, 0, zona).withZoneSameInstant(ZoneOffset.UTC).toInstant();
    }

    public java.time.Instant inicioMesSiguiente(int anio, int mes) {
        return ZonedDateTime.of(anio, mes, 1, 0, 0, 0, 0, zona).plusMonths(1).withZoneSameInstant(ZoneOffset.UTC)
                .toInstant();
    }
}
