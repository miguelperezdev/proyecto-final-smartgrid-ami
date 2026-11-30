package co.edu.icesi.ami.monolito.persistencia;

import co.edu.icesi.ami.monolito.dominio.Lectura;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** Repository de lecturas en tiempo real. La telemetria historica se carga con COPY en el importador. */
public final class RepositorioLecturas {

    private static final String INSERTAR = """
            INSERT INTO lectura_tiempo_real
                (meter_id, transformer_id, ts, voltaje_rms, potencia_kw, energia_kwh, codigo_evento)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (meter_id, ts) DO NOTHING""";

    /** Inserta la lectura. Devuelve false si ya existia (reintento del emisor). */
    public boolean insertarTiempoReal(Connection c, Lectura l) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(INSERTAR)) {
            ps.setString(1, l.meterId());
            ps.setString(2, l.transformerId());
            ps.setObject(3, OffsetDateTime.ofInstant(l.timestamp(), ZoneOffset.UTC));
            ps.setFloat(4, (float) l.voltajeRms());
            ps.setFloat(5, (float) l.potenciaKw());
            ps.setDouble(6, l.energiaKwh());
            ps.setShort(7, l.evento().codigo());
            return ps.executeUpdate() == 1;
        }
    }
}
