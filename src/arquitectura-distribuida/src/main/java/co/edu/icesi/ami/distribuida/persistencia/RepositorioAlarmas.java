package co.edu.icesi.ami.distribuida.persistencia;

import co.edu.icesi.ami.distribuida.dominio.Alarma;
import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import co.edu.icesi.ami.distribuida.dominio.EstadoAlarma;
import co.edu.icesi.ami.distribuida.dominio.Lectura;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Repository de alarmas. */
public final class RepositorioAlarmas {

    /** Abre una alarma para un evento critico. Devuelve false si ya existia. */
    public boolean abrir(Connection c, Lectura l, String circuitId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO alarma (meter_id, transformer_id, circuit_id, ts, codigo_evento)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (meter_id, ts, codigo_evento) DO NOTHING""")) {
            ps.setString(1, l.meterId());
            ps.setString(2, l.transformerId());
            ps.setString(3, circuitId);
            ps.setObject(4, OffsetDateTime.ofInstant(l.timestamp(), ZoneOffset.UTC));
            ps.setShort(5, l.evento().codigo());
            return ps.executeUpdate() == 1;
        }
    }

    /** Bloquea la fila para cambiar su estado dentro de la transaccion. */
    public Optional<Alarma> buscarParaActualizar(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(SELECT + " WHERE id = ? FOR UPDATE")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(leer(rs)) : Optional.empty();
            }
        }
    }

    public Optional<Alarma> buscar(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(leer(rs)) : Optional.empty();
            }
        }
    }

    public void cambiarEstado(Connection c, long id, EstadoAlarma nuevo) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                UPDATE alarma SET estado = ?,
                    cerrada_en = CASE WHEN ? = 'NORMALIZADA' THEN now() ELSE cerrada_en END
                WHERE id = ?""")) {
            ps.setString(1, nuevo.name());
            ps.setString(2, nuevo.name());
            ps.setLong(3, id);
            ps.executeUpdate();
        }
    }

    /** Compare-and-set: cambia el estado solo si sigue siendo el esperado. Devuelve false si otro lo cambio antes. */
    public boolean cambiarEstadoSi(Connection c, long id, EstadoAlarma esperado, EstadoAlarma nuevo)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                UPDATE alarma SET estado = ?,
                    cerrada_en = CASE WHEN ? = 'NORMALIZADA' THEN now() ELSE cerrada_en END
                WHERE id = ? AND estado = ?""")) {
            ps.setString(1, nuevo.name());
            ps.setString(2, nuevo.name());
            ps.setLong(3, id);
            ps.setString(4, esperado.name());
            return ps.executeUpdate() == 1;
        }
    }

    /** Alarmas pendientes (ABIERTA o ATENDIDA) de los circuitos indicados, mas recientes primero. */
    public List<Alarma> pendientes(Connection c, List<String> circuitos, int limite) throws SQLException {
        List<Alarma> lista = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(SELECT
                + " WHERE estado <> 'NORMALIZADA' AND circuit_id = ANY (?) ORDER BY ts DESC LIMIT ?")) {
            ps.setArray(1, c.createArrayOf("text", circuitos.toArray()));
            ps.setInt(2, limite);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lista.add(leer(rs));
                }
            }
        }
        return lista;
    }

    private static final String SELECT = """
            SELECT id, meter_id, transformer_id, circuit_id, ts, codigo_evento, estado, abierta_en, cerrada_en
            FROM alarma""";

    private static Alarma leer(ResultSet rs) throws SQLException {
        return new Alarma(
                rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                instante(rs.getObject(5, OffsetDateTime.class)),
                CodigoEvento.desdeCodigo(rs.getShort(6)),
                EstadoAlarma.valueOf(rs.getString(7)),
                instante(rs.getObject(8, OffsetDateTime.class)),
                instante(rs.getObject(9, OffsetDateTime.class)));
    }

    private static Instant instante(OffsetDateTime odt) {
        return odt == null ? null : odt.toInstant();
    }
}
