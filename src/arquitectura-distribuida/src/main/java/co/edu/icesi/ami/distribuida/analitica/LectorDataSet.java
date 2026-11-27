package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.distribuida.persistencia.BaseDatos;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioParticiones;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;

/**
 * Componente LectorDataSet (IDataReader): lee el historico de un anio de la tabla particionada por mes.
 * Cada llamada usa su propia conexion y consulta un solo mes (PostgreSQL descarta las demas particiones),
 * asi las tareas del Fork/Join no comparten ni conexion ni particion.
 *
 * Como en el monolito, la sesion fija {@code max_parallel_workers_per_gather}: el paralelismo del balance debe
 * venir solo del Fork/Join y no de PostgreSQL, para que la comparacion mida la arquitectura.
 */
public final class LectorDataSet implements IDataReader {

    private final BaseDatos bd;
    private final RepositorioParticiones particiones;
    private final int fetchSize;
    private final int trabajadoresPostgres;

    public LectorDataSet(BaseDatos bd, RepositorioParticiones particiones, int fetchSize, int trabajadoresPostgres) {
        this.bd = bd;
        this.particiones = particiones;
        this.fetchSize = fetchSize;
        this.trabajadoresPostgres = trabajadoresPostgres;
    }

    @Override
    public long leerMes(int anio, int mes, Collection<String> transformadores, ReceptorFilas receptor)
            throws SQLException {
        boolean filtrar = transformadores != null && !transformadores.isEmpty();
        String sql = "SELECT meter_id, energia_kwh, codigo_evento FROM lectura_historica "
                + "WHERE ts >= ? AND ts < ?" + (filtrar ? " AND transformer_id = ANY (?)" : "");
        long filas = 0;
        try (Connection c = bd.nuevaConexion()) {
            c.setAutoCommit(false); // necesario para que PostgreSQL entregue el resultado por cursor
            try (Statement st = c.createStatement()) {
                st.execute("SET max_parallel_workers_per_gather = " + trabajadoresPostgres);
            }
            try (PreparedStatement ps = c.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY,
                    ResultSet.CONCUR_READ_ONLY)) {
                ps.setFetchSize(fetchSize);
                ps.setObject(1, OffsetDateTime.ofInstant(particiones.inicioMes(anio, mes), ZoneOffset.UTC));
                ps.setObject(2, OffsetDateTime.ofInstant(particiones.inicioMesSiguiente(anio, mes), ZoneOffset.UTC));
                if (filtrar) {
                    ps.setArray(3, c.createArrayOf("text", transformadores.toArray()));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        receptor.fila(rs.getString(1), rs.getDouble(2), rs.getShort(3));
                        filas++;
                    }
                }
            }
            c.commit();
        }
        return filas;
    }
}
