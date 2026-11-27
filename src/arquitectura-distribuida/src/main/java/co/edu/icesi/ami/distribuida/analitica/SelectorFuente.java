package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.distribuida.persistencia.BaseDatos;
import co.edu.icesi.ami.distribuida.util.Log;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Decide de donde lee cada corrida: del almacen columnar si esta configurado y corresponde a la carga actual del
 * historico; si no, de PostgreSQL. Nunca se calcula sobre una copia desactualizada.
 */
public final class SelectorFuente implements AutoCloseable {

    private final IDataReader postgres;
    private final BaseDatos bd;
    private final Path raiz;
    private final boolean columnar;
    private final boolean precargar;
    private AlmacenColumnar abierto;
    private int anioAbierto;
    private long versionAbierta;

    public SelectorFuente(IDataReader postgres, BaseDatos bd, Path raiz, boolean columnar, boolean precargar) {
        this.postgres = postgres;
        this.bd = bd;
        this.raiz = raiz;
        this.columnar = columnar;
        this.precargar = precargar;
    }

    public long versionHistorico() throws SQLException {
        try (Connection c = bd.nuevaConexion(); Statement st = c.createStatement();
                // is_called distingue la secuencia sin usar del primer nextval: los dos dejan last_value en 1.
                ResultSet rs = st.executeQuery(
                        "SELECT CASE WHEN is_called THEN last_value ELSE 0 END FROM historico_version")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    public synchronized IDataReader para(int anio) {
        if (!columnar) {
            return postgres;
        }
        try {
            long actual = versionHistorico();
            if (abierto != null && anioAbierto == anio && versionAbierta == actual) {
                return abierto;
            }
            long guardada = AlmacenColumnar.version(raiz, anio);
            if (guardada != actual) {
                Log.error("Almacen columnar %s en %s: se lee de PostgreSQL (lento). Ejecute el comando 'columnar'.",
                        guardada < 0 ? "ausente" : "desactualizado", raiz.toAbsolutePath());
                return postgres;
            }
            abierto = AlmacenColumnar.abrir(raiz, anio, precargar);
            anioAbierto = anio;
            versionAbierta = actual;
            Log.info("Almacen columnar %d abierto: %,d filas%s", anio, abierto.filas(),
                    precargar ? " (precargado en memoria)" : "");
            return abierto;
        } catch (IOException | SQLException e) {
            Log.error("No se pudo usar el almacen columnar (%s): se lee de PostgreSQL", e.getMessage());
            return postgres;
        }
    }

    @Override
    public synchronized void close() {
        if (abierto != null) {
            abierto.close();
            abierto = null;
        }
    }
}
