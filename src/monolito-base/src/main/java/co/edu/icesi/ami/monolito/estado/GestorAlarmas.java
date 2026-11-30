package co.edu.icesi.ami.monolito.estado;

import co.edu.icesi.ami.monolito.dominio.Alarma;
import co.edu.icesi.ami.monolito.dominio.EstadoAlarma;
import co.edu.icesi.ami.monolito.dominio.EstadoTransformador;
import co.edu.icesi.ami.monolito.persistencia.BaseDatos;
import co.edu.icesi.ami.monolito.persistencia.RepositorioAlarmas;
import co.edu.icesi.ami.monolito.persistencia.RepositorioEstado;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

/** Ciclo de vida de las alarmas desde la consola: ABIERTA -> ATENDIDA -> NORMALIZADA. */
public final class GestorAlarmas {

    private final BaseDatos bd;
    private final EstadoRed estadoRed;
    private final RepositorioAlarmas repoAlarmas;
    private final RepositorioEstado repoEstado;

    public GestorAlarmas(BaseDatos bd, EstadoRed estadoRed, RepositorioAlarmas repoAlarmas,
            RepositorioEstado repoEstado) {
        this.bd = bd;
        this.estadoRed = estadoRed;
        this.repoAlarmas = repoAlarmas;
        this.repoEstado = repoEstado;
    }

    /** Cambia el estado. Devuelve un mensaje de error o vacio si se aplico. */
    public Optional<String> cambiarEstado(long idAlarma, EstadoAlarma nuevo) throws SQLException {
        Alarma vista;
        try (Connection c = bd.nuevaConexion()) {
            Optional<Alarma> a = repoAlarmas.buscar(c, idAlarma);
            if (a.isEmpty()) {
                return Optional.of("No existe la alarma " + idAlarma);
            }
            vista = a.get();
        }
        synchronized (estadoRed.candado(vista.transformerId())) {
            try (Connection c = bd.nuevaConexion()) {
                c.setAutoCommit(false);
                Alarma actual = repoAlarmas.buscarParaActualizar(c, idAlarma).orElseThrow();
                if (!actual.estado().puedePasarA(nuevo)) {
                    c.rollback();
                    return Optional.of("No se puede pasar de " + actual.estado() + " a " + nuevo);
                }
                repoAlarmas.cambiarEstado(c, idAlarma, nuevo);
                int delta = actual.estado().pendiente() && !nuevo.pendiente() ? -1 : 0;
                EstadoTransformador e = estadoRed.actual(actual.transformerId()).conCambioAlarmas(delta);
                if (delta != 0) {
                    repoEstado.guardar(c, e);
                }
                c.commit();
                estadoRed.publicar(e);
                return Optional.empty();
            }
        }
    }
}
