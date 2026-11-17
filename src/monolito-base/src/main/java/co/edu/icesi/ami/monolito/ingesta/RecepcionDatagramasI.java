package co.edu.icesi.ami.monolito.ingesta;

import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.IRecepcionDatagramas;
import co.edu.icesi.ami.contrato.ResultadoAck;
import co.edu.icesi.ami.monolito.dominio.Lectura;
import co.edu.icesi.ami.monolito.metricas.RegistroMetricas;
import co.edu.icesi.ami.monolito.util.Log;
import com.zeroc.Ice.Current;
import java.sql.SQLException;

/**
 * Servant Ice de IRecepcionDatagramas (componente ReceptorDatagramasAMI en el monolito).
 * Responde el ACK en la misma llamada, despues de guardar: no hay cola ni broker de por medio.
 */
public final class RecepcionDatagramasI implements IRecepcionDatagramas {

    private final ServicioIngesta servicio;
    private final RegistroMetricas metricas;

    public RecepcionDatagramasI(ServicioIngesta servicio, RegistroMetricas metricas) {
        this.servicio = servicio;
        this.metricas = metricas;
    }

    @Override
    public Ack enviar(Datagrama d, Current current) {
        return procesar(d);
    }

    @Override
    public Ack[] enviarLote(Datagrama[] lote, Current current) {
        Ack[] acks = new Ack[lote.length];
        for (int i = 0; i < lote.length; i++) {
            acks[i] = procesar(lote[i]);
        }
        return acks;
    }

    private Ack procesar(Datagrama d) {
        long t0 = System.nanoTime();
        long recibido = System.currentTimeMillis();
        String meter = d.meterId == null ? "" : d.meterId;
        Lectura l;
        try {
            l = TraductorDatagrama.aLectura(d);
        } catch (RuntimeException e) {
            metricas.registrar(recibido, meter, "?", RegistroMetricas.Resultado.RECHAZADO, System.nanoTime() - t0);
            return new Ack(ResultadoAck.Rechazado, e.getMessage(), System.currentTimeMillis());
        }
        try {
            ServicioIngesta.Resultado r = servicio.procesar(l);
            RegistroMetricas.Resultado rm = switch (r.tipo()) {
                case ACEPTADO -> RegistroMetricas.Resultado.ACEPTADO;
                case DUPLICADO -> RegistroMetricas.Resultado.DUPLICADO;
                case RECHAZADO -> RegistroMetricas.Resultado.RECHAZADO;
            };
            metricas.registrar(recibido, meter, l.evento().name(), rm, System.nanoTime() - t0);
            ResultadoAck ra = switch (r.tipo()) {
                case ACEPTADO -> ResultadoAck.Aceptado;
                case DUPLICADO -> ResultadoAck.Duplicado;
                case RECHAZADO -> ResultadoAck.Rechazado;
            };
            return new Ack(ra, r.detalle(), System.currentTimeMillis());
        } catch (SQLException e) {
            metricas.registrar(recibido, meter, l.evento().name(), RegistroMetricas.Resultado.ERROR,
                    System.nanoTime() - t0);
            Log.error("Fallo al guardar %s %s: %s", meter, l.timestamp(), e.getMessage());
            // Sin ACK: Ice entrega UnknownException al emisor, que debe reintentar.
            throw new IllegalStateException("No se pudo guardar el datagrama: " + e.getMessage(), e);
        }
    }
}
