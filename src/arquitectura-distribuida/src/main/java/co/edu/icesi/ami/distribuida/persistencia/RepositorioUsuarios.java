package co.edu.icesi.ami.distribuida.persistencia;

import co.edu.icesi.ami.contrato.CuentaUsuario;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.util.Claves;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Cuentas de la tabla {@code usuario} (base ami_cod). */
public final class RepositorioUsuarios {

    /**
     * Deja la tabla igual a la lista {@code almacenamiento.usuarios} del YAML, en una sola transaccion: el YAML es la
     * forma de administrar las cuentas y la base es de donde se consultan.
     */
    public int sincronizar(Connection c, List<Configuracion> usuarios) throws SQLException {
        boolean automatico = c.getAutoCommit();
        c.setAutoCommit(false);
        try (Statement borrar = c.createStatement();
                PreparedStatement insertar = c.prepareStatement(
                        "INSERT INTO usuario (nombre, huella_clave, rol, zonas) VALUES (?, ?, ?, ?)")) {
            borrar.executeUpdate("DELETE FROM usuario");
            for (Configuracion u : usuarios) {
                insertar.setString(1, u.requerido("nombre"));
                insertar.setString(2, Claves.huella(u.requerido("clave")));
                insertar.setString(3, u.requerido("rol").toUpperCase(Locale.ROOT));
                insertar.setArray(4, c.createArrayOf("text", u.lista("zonas").toArray()));
                insertar.executeUpdate();
            }
            c.commit();
            return usuarios.size();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(automatico);
        }
    }

    public Optional<CuentaUsuario> buscar(Connection c, String nombre) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT huella_clave, rol, zonas FROM usuario WHERE nombre = ?")) {
            ps.setString(1, nombre);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new CuentaUsuario(nombre, rs.getString(1), rs.getString(2),
                        (String[]) rs.getArray(3).getArray()));
            }
        }
    }
}
