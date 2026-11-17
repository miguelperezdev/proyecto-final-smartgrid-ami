package co.edu.icesi.ami.monolito.ingesta;

import co.edu.icesi.ami.monolito.dominio.EstadoTransformador;
import co.edu.icesi.ami.monolito.dominio.Lectura;
import co.edu.icesi.ami.monolito.estado.EstadoRed;
import co.edu.icesi.ami.monolito.persistencia.BaseDatos;
import co.edu.icesi.ami.monolito.persistencia.RepositorioAlarmas;
import co.edu.icesi.ami.monolito.persistencia.RepositorioEstado;
import co.edu.icesi.ami.monolito.persistencia.RepositorioLecturas;
import co.edu.icesi.ami.monolito.topologia.CatalogoTopologia;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

/**
 * Procesamiento sincrono de una lectura: validar, guardar, abrir alarma, actualizar estado y confirmar.
 * Todo ocurre en el hilo que atiende la llamada Ice; el ACK se devuelve despues del COMMIT.
 */
public final class ServicioIngesta {

    public enum Tipo { ACEPTADO, DUPLICADO, RECHAZADO }

    public record Resultado(Tipo tipo, String detalle) {
        static Resultado aceptado() {
            return new Resultado(Tipo.ACEPTADO, "");
        }
    }

    private final BaseDatos bd;
    private final CatalogoTopologia catalogo;
    private final EstadoRed estadoRed;
    private final ValidadorDatagrama validador;
    private final RepositorioLecturas repoLecturas;
    private final RepositorioAlarmas repoAlarmas;
    private final RepositorioEstado repoEstado;

    public ServicioIngesta(BaseDatos bd, CatalogoTopologia catalogo, EstadoRed estadoRed, ValidadorDatagrama validador,
            RepositorioLecturas repoLecturas, RepositorioAlarmas repoAlarmas, RepositorioEstado repoEstado) {
        this.bd = bd;
        this.catalogo = catalogo;
        this.estadoRed = estadoRed;
        this.validador = validador;
        this.repoLecturas = repoLecturas;
        this.repoAlarmas = repoAlarmas;
        this.repoEstado = repoEstado;
    }

    /**
     * Procesa la lectura. Un error de base de datos se propaga como excepcion: el emisor no recibe ACK y
     * debe reintentar; si la lectura alcanzo a guardarse, el reintento recibira DUPLICADO.
     */
    public Resultado procesar(Lectura l) throws SQLException {
        Optional<String> error = validador.validar(l);
        if (error.isPresent()) {
            return new Resultado(Tipo.RECHAZADO, error.get());
        }
        synchronized (estadoRed.candado(l.transformerId())) {
            Connection c = bd.conexionDelHilo();
            try {
                if (!repoLecturas.insertarTiempoReal(c, l)) {
                    c.rollback();
                    return new Resultado(Tipo.DUPLICADO, "");
                }
                int alarmasNuevas = 0;
                if (l.evento().esCritico() && repoAlarmas.abrir(c, l, catalogo.circuitoDe(l.transformerId()))) {
                    alarmasNuevas = 1;
                }
                EstadoTransformador nuevo = estadoRed.actual(l.transformerId()).conLectura(l, alarmasNuevas);
                repoEstado.guardar(c, nuevo);
                c.commit();
                estadoRed.publicar(nuevo);
                return Resultado.aceptado();
            } catch (SQLException | RuntimeException e) {
                try {
                    c.rollback();
                } catch (SQLException ignorada) {
                    // la conexion se descarta abajo
                }
                bd.descartarConexionDelHilo();
                throw e;
            }
        }
    }
}
