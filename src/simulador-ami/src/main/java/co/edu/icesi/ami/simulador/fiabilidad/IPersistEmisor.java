package co.edu.icesi.ami.simulador.fiabilidad;

import co.edu.icesi.ami.contrato.Datagrama;
import java.io.IOException;
import java.util.List;

/**
 * Interfaz IPersistEmisor del nodo 1: almacen del emisor para los datagramas que todavia no tienen ACK
 * (Guaranteed Delivery del lado del productor).
 */
public interface IPersistEmisor extends AutoCloseable {

    /** Guarda los datagramas. Al retornar ya estan en disco: se puede enviar. */
    void guardar(List<Datagrama> datagramas) throws IOException;

    /** El destino confirmo el datagrama (aceptado o duplicado): deja de estar pendiente. */
    void confirmar(Datagrama d) throws IOException;

    /**
     * El destino lo rechazo. Sigue pendiente porque la causa puede ser pasajera (cola llena); tras varios rechazos se
     * aparta al archivo de rechazados. Devuelve true si se aparto.
     */
    boolean rechazar(Datagrama d, String motivo) throws IOException;

    /** Los que siguen sin confirmar, en el orden en que se guardaron. */
    List<Datagrama> pendientes();

    @Override
    void close() throws IOException;
}
