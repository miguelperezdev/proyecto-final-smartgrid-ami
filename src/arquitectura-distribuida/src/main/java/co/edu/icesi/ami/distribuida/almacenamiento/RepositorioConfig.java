package co.edu.icesi.ami.distribuida.almacenamiento;

import co.edu.icesi.ami.contrato.CuentaUsuario;
import co.edu.icesi.ami.contrato.IConfigStore;
import co.edu.icesi.ami.contrato.Topologia;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.persistencia.BaseDatos;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioUsuarios;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import com.zeroc.Ice.Current;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Componente RepositorioConfig del nodo 3 (IConfigStore): la topologia de la red y las cuentas de usuario.
 * La topologia es de solo lectura y cabe en memoria (4 circuitos, 80 transformadores, 720 medidores),
 * asi que se carga una vez y se sirve sin ir a la base en cada llamada.
 */
public final class RepositorioConfig implements IConfigStore {

    private final Topologia topologia;

    private final BaseDatos bd;
    private final RepositorioUsuarios usuarios = new RepositorioUsuarios();

    public RepositorioConfig(BaseDatos bd, CatalogoTopologia catalogo, List<Medidor> medidores) {
        this.bd = bd;
        this.topologia = Convertidores.aDto(catalogo, new ArrayList<>(medidores));
    }

    @Override
    public Topologia obtenerTopologia(Current current) {
        return topologia;
    }

    @Override
    public CuentaUsuario[] buscarCuenta(String nombre, Current current) {
        // Solo se usa al iniciar sesion: una conexion por consulta es suficiente.
        try (Connection c = bd.nuevaConexion()) {
            return usuarios.buscar(c, nombre).map(u -> new CuentaUsuario[] {u}).orElseGet(() -> new CuentaUsuario[0]);
        } catch (SQLException e) {
            throw new IllegalStateException("No se pudo consultar la cuenta", e);
        }
    }
}
