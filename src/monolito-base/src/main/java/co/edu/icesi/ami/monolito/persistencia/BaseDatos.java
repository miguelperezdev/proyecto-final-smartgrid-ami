package co.edu.icesi.ami.monolito.persistencia;

import co.edu.icesi.ami.monolito.config.Configuracion;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Acceso a PostgreSQL sin pool externo.
 * Cada hilo de ingesta usa su propia conexion (ThreadLocal) en modo transaccional;
 * la consola y los comandos por lotes abren conexiones propias.
 */
public final class BaseDatos implements AutoCloseable {

    private final Configuracion.BaseDatos cfg;
    private final String zonaHoraria;
    private final ThreadLocal<Connection> conexionDelHilo = new ThreadLocal<>();
    private final List<Connection> abiertas = new CopyOnWriteArrayList<>();

    public BaseDatos(Configuracion.BaseDatos cfg, String zonaHoraria) {
        this.cfg = cfg;
        this.zonaHoraria = zonaHoraria;
    }

    /** Conexion nueva con autocommit y la zona horaria del dataset. El llamador la cierra. */
    public Connection nuevaConexion() throws SQLException {
        Connection c = DriverManager.getConnection(cfg.url(), cfg.usuario(), cfg.clave());
        try (Statement st = c.createStatement()) {
            st.execute("SET TimeZone = '" + zonaHoraria.replace("'", "''") + "'");
        }
        return c;
    }

    /** Conexion transaccional (autocommit apagado) reservada para el hilo actual. */
    public Connection conexionDelHilo() throws SQLException {
        Connection c = conexionDelHilo.get();
        if (c == null || c.isClosed()) {
            c = nuevaConexion();
            c.setAutoCommit(false);
            conexionDelHilo.set(c);
            abiertas.add(c);
        }
        return c;
    }

    /** Descarta la conexion del hilo despues de un error, para que la siguiente llamada abra una sana. */
    public void descartarConexionDelHilo() {
        Connection c = conexionDelHilo.get();
        conexionDelHilo.remove();
        if (c != null) {
            abiertas.remove(c);
            try {
                c.close();
            } catch (SQLException ignorada) {
                // la conexion ya estaba rota
            }
        }
    }

    /** Crea las tablas si no existen. */
    public void crearEsquema() throws SQLException, IOException {
        String sql;
        try (InputStream in = BaseDatos.class.getResourceAsStream("/sql/esquema-monolito.sql")) {
            if (in == null) {
                throw new IOException("No se encontro /sql/esquema-monolito.sql en el classpath");
            }
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection c = nuevaConexion(); Statement st = c.createStatement()) {
            for (String sentencia : sql.split(";\\s*\\n")) {
                String limpia = sentencia.lines()
                        .filter(l -> !l.trim().startsWith("--"))
                        .reduce("", (a, b) -> a + b + "\n").trim();
                if (!limpia.isEmpty()) {
                    st.execute(limpia);
                }
            }
        }
    }

    @Override
    public void close() {
        for (Connection c : abiertas) {
            try {
                c.close();
            } catch (SQLException ignorada) {
                // cierre de mejor esfuerzo
            }
        }
        abiertas.clear();
    }
}
