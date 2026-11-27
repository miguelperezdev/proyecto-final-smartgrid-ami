package co.edu.icesi.ami.distribuida.persistencia;

import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import co.edu.icesi.ami.distribuida.dominio.EstadoOperativo;
import co.edu.icesi.ami.distribuida.dominio.EstadoTransformador;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Repository del estado de la red por transformador. */
public final class RepositorioEstado {

    public void guardar(Connection c, EstadoTransformador e) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO estado_transformador (transformer_id, circuit_id, ultimo_ts, ultimo_voltaje, ultima_potencia,
                    ultimo_evento, lecturas, alarmas_abiertas, estado)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (transformer_id) DO UPDATE SET circuit_id = EXCLUDED.circuit_id,
                    ultimo_ts = EXCLUDED.ultimo_ts, ultimo_voltaje = EXCLUDED.ultimo_voltaje,
                    ultima_potencia = EXCLUDED.ultima_potencia, ultimo_evento = EXCLUDED.ultimo_evento,
                    lecturas = EXCLUDED.lecturas, alarmas_abiertas = EXCLUDED.alarmas_abiertas,
                    estado = EXCLUDED.estado""")) {
            ps.setString(1, e.transformerId());
            ps.setString(2, e.circuitId());
            ps.setObject(3, e.ultimoTimestamp() == null ? null
                    : OffsetDateTime.ofInstant(e.ultimoTimestamp(), ZoneOffset.UTC));
            ps.setDouble(4, e.ultimoVoltaje());
            ps.setDouble(5, e.ultimaPotenciaKw());
            if (e.ultimoEvento() == null) {
                ps.setNull(6, Types.SMALLINT);
            } else {
                ps.setShort(6, e.ultimoEvento().codigo());
            }
            ps.setLong(7, e.lecturas());
            ps.setInt(8, e.alarmasAbiertas());
            ps.setString(9, e.estado().name());
            ps.executeUpdate();
        }
    }

    public List<EstadoTransformador> cargarTodos(Connection c) throws SQLException {
        List<EstadoTransformador> lista = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("""
                SELECT transformer_id, circuit_id, ultimo_ts, ultimo_voltaje, ultima_potencia, ultimo_evento,
                       lecturas, alarmas_abiertas, estado
                FROM estado_transformador""")) {
            while (rs.next()) {
                OffsetDateTime ts = rs.getObject(3, OffsetDateTime.class);
                short ev = rs.getShort(6);
                CodigoEvento evento = rs.wasNull() ? null : CodigoEvento.desdeCodigo(ev);
                lista.add(new EstadoTransformador(rs.getString(1), rs.getString(2),
                        ts == null ? null : ts.toInstant(), rs.getDouble(4), rs.getDouble(5), evento,
                        rs.getLong(7), rs.getInt(8), EstadoOperativo.valueOf(rs.getString(9))));
            }
        }
        return lista;
    }
}
