package co.edu.icesi.ami.distribuida.persistencia;

import co.edu.icesi.ami.distribuida.dominio.BalanceCircuito;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/** Repository de corridas y resultados del balance. */
public final class RepositorioBalance {

    public long crearCorrida(Connection c, String implementacion, String estrategia, double umbral, Integer anio,
            Instant inicio) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO corrida_balance (implementacion, estrategia, umbral_pct, anio, inicio)
                VALUES (?, ?, ?, ?, ?) RETURNING id_corrida""")) {
            ps.setString(1, implementacion);
            ps.setString(2, estrategia);
            ps.setDouble(3, umbral);
            if (anio == null) {
                ps.setNull(4, Types.INTEGER);
            } else {
                ps.setInt(4, anio);
            }
            ps.setObject(5, OffsetDateTime.ofInstant(inicio, ZoneOffset.UTC));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void finalizarCorrida(Connection c, long id, Instant fin, long filas, long duracionMs) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE corrida_balance SET fin = ?, filas_leidas = ?, duracion_ms = ? WHERE id_corrida = ?")) {
            ps.setObject(1, OffsetDateTime.ofInstant(fin, ZoneOffset.UTC));
            ps.setLong(2, filas);
            ps.setLong(3, duracionMs);
            ps.setLong(4, id);
            ps.executeUpdate();
        }
    }

    public void guardar(Connection c, long id, List<BalanceMensual> bs, List<BalanceCircuito> cs) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO balance_mensual (id_corrida, anio, mes, transformer_id, circuit_id, energia_inyectada_kwh,
                    energia_registrada_kwh, perdidas_kwh, porcentaje_perdidas, alarmas_tamper, clasificacion)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")) {
            for (BalanceMensual b : bs) {
                ps.setLong(1, id);
                ps.setInt(2, b.anio());
                ps.setInt(3, b.mes());
                ps.setString(4, b.transformerId());
                ps.setString(5, b.circuitId());
                ps.setDouble(6, b.energiaInyectadaKwh());
                ps.setDouble(7, b.energiaRegistradaKwh());
                ps.setDouble(8, b.perdidasKwh());
                ps.setDouble(9, b.porcentajePerdidas());
                ps.setInt(10, b.alarmasTamper());
                ps.setString(11, b.clasificacion().name());
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO balance_circuito (id_corrida, anio, mes, circuit_id, energia_inyectada_kwh,
                    energia_registrada_kwh, perdidas_kwh, porcentaje_perdidas, transformadores,
                    transformadores_criticos, clasificacion)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")) {
            for (BalanceCircuito b : cs) {
                ps.setLong(1, id);
                ps.setInt(2, b.anio());
                ps.setInt(3, b.mes());
                ps.setString(4, b.circuitId());
                ps.setDouble(5, b.energiaInyectadaKwh());
                ps.setDouble(6, b.energiaRegistradaKwh());
                ps.setDouble(7, b.perdidasKwh());
                ps.setDouble(8, b.porcentajePerdidas());
                ps.setInt(9, b.transformadores());
                ps.setInt(10, b.transformadoresCriticos());
                ps.setString(11, b.clasificacion().name());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** Ultima corrida terminada. */
    public OptionalLong ultimaCorrida(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT max(id_corrida) FROM corrida_balance WHERE fin IS NOT NULL")) {
            rs.next();
            long id = rs.getLong(1);
            return rs.wasNull() ? OptionalLong.empty() : OptionalLong.of(id);
        }
    }

    /** Resumen de una corrida con sus conteos de criticos. Vacio si no existe. */
    public java.util.Optional<Resumen> resumen(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT id_corrida, implementacion, estrategia, umbral_pct, coalesce(anio, 0), fin IS NOT NULL,
                       coalesce(filas_leidas, 0), coalesce(duracion_ms, 0),
                       (SELECT count(*) FROM balance_mensual b WHERE b.id_corrida = k.id_corrida
                            AND b.clasificacion = 'CRITICO'),
                       (SELECT count(*) FROM balance_circuito b WHERE b.id_corrida = k.id_corrida
                            AND b.clasificacion = 'CRITICO')
                FROM corrida_balance k WHERE id_corrida = ?""")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return java.util.Optional.empty();
                }
                return java.util.Optional.of(new Resumen(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getDouble(4), rs.getInt(5), rs.getBoolean(6), rs.getLong(7), rs.getLong(8), rs.getInt(9),
                        rs.getInt(10)));
            }
        }
    }

    /** Ultima corrida terminada de un anio (o de cualquier anio si anio es 0). */
    public OptionalLong ultimaCorridaDe(Connection c, int anio) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT max(id_corrida) FROM corrida_balance
                WHERE fin IS NOT NULL AND (? = 0 OR anio = ?)""")) {
            ps.setInt(1, anio);
            ps.setInt(2, anio);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                long id = rs.getLong(1);
                return rs.wasNull() ? OptionalLong.empty() : OptionalLong.of(id);
            }
        }
    }

    public record Resumen(long idCorrida, String implementacion, String estrategia, double umbralPct, int anio,
            boolean terminada, long filasLeidas, long duracionMs, int criticosTransformador, int criticosCircuito) {
    }

    public List<BalanceMensual> balances(Connection c, long id) throws SQLException {
        List<BalanceMensual> lista = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT anio, mes, transformer_id, circuit_id, energia_inyectada_kwh, energia_registrada_kwh,
                       alarmas_tamper, clasificacion
                FROM balance_mensual WHERE id_corrida = ? ORDER BY anio, mes, transformer_id""")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lista.add(new BalanceMensual(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getString(4),
                            rs.getDouble(5), rs.getDouble(6), rs.getInt(7), Clasificacion.valueOf(rs.getString(8))));
                }
            }
        }
        return lista;
    }

    public List<BalanceCircuito> circuitos(Connection c, long id) throws SQLException {
        List<BalanceCircuito> lista = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT anio, mes, circuit_id, energia_inyectada_kwh, energia_registrada_kwh, transformadores,
                       transformadores_criticos, clasificacion
                FROM balance_circuito WHERE id_corrida = ? ORDER BY anio, mes, circuit_id""")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lista.add(new BalanceCircuito(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getDouble(4),
                            rs.getDouble(5), rs.getInt(6), rs.getInt(7), Clasificacion.valueOf(rs.getString(8))));
                }
            }
        }
        return lista;
    }
}
