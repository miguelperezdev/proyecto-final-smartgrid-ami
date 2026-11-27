package co.edu.icesi.ami.distribuida.persistencia;

import co.edu.icesi.ami.distribuida.dominio.Circuito;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.dominio.Transformador;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Repository de circuitos, transformadores y medidores. */
public final class RepositorioTopologia {

    public void guardar(Connection c, Collection<Circuito> cs, Collection<Transformador> ts, Collection<Medidor> ms)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO circuito (circuit_id, nombre, subestacion_id, zona, tension_kv) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (circuit_id) DO UPDATE SET nombre = EXCLUDED.nombre,
                    subestacion_id = EXCLUDED.subestacion_id, zona = EXCLUDED.zona, tension_kv = EXCLUDED.tension_kv""")) {
            for (Circuito x : cs) {
                ps.setString(1, x.circuitId());
                ps.setString(2, x.nombre());
                ps.setString(3, x.subestacionId());
                ps.setString(4, x.zona());
                ps.setDouble(5, x.tensionKv());
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO transformador (transformer_id, circuit_id, macromedidor_id, capacidad_kva, latitud, longitud, barrio)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (transformer_id) DO UPDATE SET circuit_id = EXCLUDED.circuit_id,
                    macromedidor_id = EXCLUDED.macromedidor_id, capacidad_kva = EXCLUDED.capacidad_kva,
                    latitud = EXCLUDED.latitud, longitud = EXCLUDED.longitud, barrio = EXCLUDED.barrio""")) {
            for (Transformador x : ts) {
                ps.setString(1, x.transformerId());
                ps.setString(2, x.circuitId());
                ps.setString(3, x.macromedidorId());
                ps.setDouble(4, x.capacidadKva());
                ps.setDouble(5, x.latitud());
                ps.setDouble(6, x.longitud());
                ps.setString(7, x.barrio());
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO medidor (meter_id, transformer_id, tipo_usuario, estrato, latitud, longitud, es_macromedidor)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (meter_id) DO UPDATE SET transformer_id = EXCLUDED.transformer_id,
                    tipo_usuario = EXCLUDED.tipo_usuario, estrato = EXCLUDED.estrato, latitud = EXCLUDED.latitud,
                    longitud = EXCLUDED.longitud, es_macromedidor = EXCLUDED.es_macromedidor""")) {
            for (Medidor x : ms) {
                ps.setString(1, x.meterId());
                ps.setString(2, x.transformerId());
                ps.setString(3, x.tipoUsuario());
                if (x.estrato() == null) {
                    ps.setNull(4, Types.SMALLINT);
                } else {
                    ps.setShort(4, x.estrato().shortValue());
                }
                ps.setDouble(5, x.latitud());
                ps.setDouble(6, x.longitud());
                ps.setBoolean(7, x.esMacromedidor());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public CatalogoTopologia cargar(Connection c) throws SQLException {
        List<Circuito> cs = new ArrayList<>();
        List<Transformador> ts = new ArrayList<>();
        List<Medidor> ms = new ArrayList<>();
        try (Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT circuit_id, nombre, subestacion_id, zona, tension_kv FROM circuito")) {
                while (rs.next()) {
                    cs.add(new Circuito(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getDouble(5)));
                }
            }
            try (ResultSet rs = st.executeQuery("""
                    SELECT transformer_id, circuit_id, macromedidor_id, capacidad_kva, latitud, longitud, barrio
                    FROM transformador""")) {
                while (rs.next()) {
                    ts.add(new Transformador(rs.getString(1), rs.getString(2), rs.getString(3), rs.getDouble(4),
                            rs.getDouble(5), rs.getDouble(6), rs.getString(7)));
                }
            }
            try (ResultSet rs = st.executeQuery("""
                    SELECT meter_id, transformer_id, tipo_usuario, estrato, latitud, longitud, es_macromedidor
                    FROM medidor""")) {
                while (rs.next()) {
                    int estrato = rs.getInt(4);
                    Integer e = rs.wasNull() ? null : estrato;
                    ms.add(new Medidor(rs.getString(1), rs.getString(2), rs.getString(3), e, rs.getDouble(5),
                            rs.getDouble(6), rs.getBoolean(7)));
                }
            }
        }
        return new CatalogoTopologia(cs, ts, ms);
    }
}
