package co.edu.icesi.ami.distribuida.almacenamiento;

import co.edu.icesi.ami.contrato.IDataReader;
import co.edu.icesi.ami.contrato.LecturaFallida;
import co.edu.icesi.ami.contrato.LoteLecturas;
import co.edu.icesi.ami.distribuida.persistencia.BaseDatos;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioParticiones;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * IDataReader que RepositorioAMI ofrece a los Workers del nodo 6: entrega una particion mensual de
 * {@code lectura_historica} por lotes en columnas. Cada cursor tiene su propia conexion y consulta un solo mes
 * (PostgreSQL descarta las demas particiones); un Worker que cae deja un cursor abandonado y este vence solo.
 *
 * Como en el monolito, la sesion fija {@code max_parallel_workers_per_gather}: el paralelismo del balance debe venir
 * de los Workers y no de PostgreSQL, para que la comparacion mida la arquitectura.
 *
 * Es un servant aparte de {@link RepositorioAMI} porque un servant de Ice no puede implementar dos interfaces Slice;
 * en el Deployment las dos interfaces las ofrece el mismo componente.
 */
public final class DataReaderAMI implements IDataReader, AutoCloseable {

    private static final class Cursor {
        final Connection conexion;
        final ResultSet filas;
        final Map<String, Short> indices = new HashMap<>();
        volatile long ultimoUsoMs = System.currentTimeMillis();

        Cursor(Connection conexion, ResultSet filas) {
            this.conexion = conexion;
            this.filas = filas;
        }

        void cerrar() {
            try {
                filas.close();
            } catch (SQLException ignorada) {
                // se cierra la conexion de todos modos
            }
            try {
                conexion.rollback();
                conexion.close();
            } catch (SQLException ignorada) {
                // nada mas que hacer
            }
        }
    }

    private final BaseDatos bd;
    private final RepositorioParticiones particiones;
    private final int fetchSize;
    private final int trabajadoresPostgres;
    private final long inactivoMs;
    private final Map<Long, Cursor> cursores = new ConcurrentHashMap<>();
    private final AtomicLong secuencia = new AtomicLong();
    private final ScheduledExecutorService limpieza = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "data-reader-limpieza");
        t.setDaemon(true);
        return t;
    });

    public DataReaderAMI(BaseDatos bd, RepositorioParticiones particiones, int fetchSize, int trabajadoresPostgres,
            long inactivoSegundos) {
        this.bd = bd;
        this.particiones = particiones;
        this.fetchSize = fetchSize;
        this.trabajadoresPostgres = trabajadoresPostgres;
        this.inactivoMs = inactivoSegundos * 1000L;
        limpieza.scheduleWithFixedDelay(this::vencer, 10, 10, TimeUnit.SECONDS);
    }

    @Override
    public long versionHistorico(Current current) {
        try (Connection c = bd.nuevaConexion(); Statement st = c.createStatement();
                // is_called distingue la secuencia sin usar del primer nextval: los dos dejan last_value en 1.
                ResultSet rs = st.executeQuery(
                        "SELECT CASE WHEN is_called THEN last_value ELSE 0 END FROM historico_version")) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException("No se pudo leer la version del historico: " + e.getMessage(), e);
        }
    }

    @Override
    public long abrirParticion(int anio, int mes, String[] medidores, Current current) throws LecturaFallida {
        boolean filtrar = medidores != null && medidores.length > 0;
        String sql = "SELECT meter_id, energia_kwh, codigo_evento FROM lectura_historica WHERE ts >= ? AND ts < ?"
                + (filtrar ? " AND meter_id = ANY (?)" : "");
        Connection c = null;
        try {
            c = bd.nuevaConexion();
            c.setAutoCommit(false); // necesario para que PostgreSQL entregue el resultado por cursor
            try (Statement st = c.createStatement()) {
                st.execute("SET max_parallel_workers_per_gather = " + trabajadoresPostgres);
            }
            PreparedStatement ps = c.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            ps.setFetchSize(fetchSize);
            ps.setObject(1, OffsetDateTime.ofInstant(particiones.inicioMes(anio, mes), ZoneOffset.UTC));
            ps.setObject(2, OffsetDateTime.ofInstant(particiones.inicioMesSiguiente(anio, mes), ZoneOffset.UTC));
            if (filtrar) {
                ps.setArray(3, c.createArrayOf("text", medidores));
            }
            long id = secuencia.incrementAndGet();
            cursores.put(id, new Cursor(c, ps.executeQuery()));
            return id;
        } catch (SQLException e) {
            if (c != null) {
                try {
                    c.close();
                } catch (SQLException ignorada) {
                    // ya se informa el fallo original
                }
            }
            throw new LecturaFallida("No se pudo abrir " + anio + "-" + mes + ": " + e.getMessage());
        }
    }

    @Override
    public LoteLecturas siguienteLote(long cursor, int max, Current current) throws LecturaFallida {
        Cursor k = cursores.get(cursor);
        if (k == null) {
            throw new LecturaFallida("Cursor " + cursor + " desconocido o vencido");
        }
        synchronized (k) {
            k.ultimoUsoMs = System.currentTimeMillis();
            int tope = Math.max(1, max);
            short[] medidor = new short[tope];
            double[] energia = new double[tope];
            byte[] codigo = new byte[tope];
            List<String> nuevos = new ArrayList<>();
            int n = 0;
            try {
                while (n < tope && k.filas.next()) {
                    String id = k.filas.getString(1);
                    Short indice = k.indices.get(id);
                    if (indice == null) {
                        if (k.indices.size() >= Short.MAX_VALUE) {
                            throw new LecturaFallida("La particion tiene mas de " + Short.MAX_VALUE + " medidores");
                        }
                        indice = (short) k.indices.size();
                        k.indices.put(id, indice);
                        nuevos.add(id);
                    }
                    medidor[n] = indice;
                    energia[n] = k.filas.getDouble(2);
                    codigo[n] = (byte) k.filas.getShort(3);
                    n++;
                }
            } catch (SQLException e) {
                cerrarCursor(cursor);
                throw new LecturaFallida("Fallo al leer el cursor " + cursor + ": " + e.getMessage());
            }
            boolean fin = n < tope;
            if (fin) {
                cerrarCursor(cursor);
            }
            return new LoteLecturas(nuevos.toArray(new String[0]), Arrays.copyOf(medidor, n),
                    Arrays.copyOf(energia, n), Arrays.copyOf(codigo, n), fin);
        }
    }

    @Override
    public void cerrarParticion(long cursor, Current current) {
        cerrarCursor(cursor);
    }

    private void cerrarCursor(long id) {
        Cursor k = cursores.remove(id);
        if (k != null) {
            k.cerrar();
        }
    }

    /** Cierra los cursores que su Worker abandono (cayo o perdio la conexion). */
    private void vencer() {
        long limite = System.currentTimeMillis() - inactivoMs;
        cursores.forEach((id, k) -> {
            if (k.ultimoUsoMs < limite) {
                Log.error("IDataReader: cursor %d inactivo, se cierra", id);
                cerrarCursor(id);
            }
        });
    }

    @Override
    public void close() {
        limpieza.shutdownNow();
        new ArrayList<>(cursores.keySet()).forEach(this::cerrarCursor);
    }
}
