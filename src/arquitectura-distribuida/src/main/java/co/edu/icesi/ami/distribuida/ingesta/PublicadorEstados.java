package co.edu.icesi.ami.distribuida.ingesta;

import co.edu.icesi.ami.contrato.AlarmaDto;
import co.edu.icesi.ami.contrato.EstadoTransformador;
import co.edu.icesi.ami.contrato.IStateObserverPrx;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.LocalException;
import com.zeroc.IceStorm.NoSuchTopic;
import com.zeroc.IceStorm.TopicExists;
import com.zeroc.IceStorm.TopicManagerPrx;
import com.zeroc.IceStorm.TopicPrx;
import java.util.List;

/**
 * Publicador del Observer sobre IceStorm. ProcesadorEventos publica aqui cada cambio de estado y de alarma en el
 * topico {@code estados-red}; IceStorm los reparte a todos los suscriptores (NotificadorEstados del nodo 5).
 *
 * La publicacion es oneway: si IceStorm no esta disponible el procesamiento no se detiene. Se reintenta la
 * conexion cada {@code reintentoMs} y mientras tanto los avisos se descartan (los dashboards se resincronizan
 * al reconectar con el estado guardado, que es la fuente de verdad).
 */
public final class PublicadorEstados {

    private final Communicator comunicador;
    private final String proxyGestor;
    private final String topico;
    private final long reintentoMs;
    private volatile IStateObserverPrx publicador;
    private volatile long proximoIntentoMs;
    private volatile long descartados;

    public PublicadorEstados(Communicator comunicador, String proxyGestor, String topico, long reintentoMs) {
        this.comunicador = comunicador;
        this.proxyGestor = proxyGestor;
        this.topico = topico;
        this.reintentoMs = reintentoMs;
    }

    public void publicarEstados(List<EstadoTransformador> estados) {
        IStateObserverPrx p = obtener();
        if (p == null) {
            descartados += estados.size();
            return;
        }
        try {
            for (EstadoTransformador e : estados) {
                p.estadoCambiado(e);
            }
        } catch (LocalException e) {
            fallo(e);
        }
    }

    public void publicarAlarma(AlarmaDto alarma) {
        IStateObserverPrx p = obtener();
        if (p == null) {
            descartados++;
            return;
        }
        try {
            p.alarmaCambiada(alarma);
        } catch (LocalException e) {
            fallo(e);
        }
    }

    public long descartados() {
        return descartados;
    }

    private void fallo(LocalException e) {
        Log.error("IceStorm: fallo al publicar (%s); se reintenta la conexion", e.getClass().getSimpleName());
        publicador = null;
        proximoIntentoMs = System.currentTimeMillis() + reintentoMs;
    }

    private synchronized IStateObserverPrx obtener() {
        if (publicador != null) {
            return publicador;
        }
        if (System.currentTimeMillis() < proximoIntentoMs) {
            return null;
        }
        try {
            TopicManagerPrx gestor = TopicManagerPrx.checkedCast(comunicador.stringToProxy(proxyGestor));
            if (gestor == null) {
                throw new IllegalStateException("el proxy no es un TopicManager: " + proxyGestor);
            }
            TopicPrx topic;
            try {
                topic = gestor.retrieve(topico);
            } catch (NoSuchTopic e) {
                try {
                    topic = gestor.create(topico);
                } catch (TopicExists ya) {
                    topic = gestor.retrieve(topico);
                }
            }
            publicador = IStateObserverPrx.uncheckedCast(topic.getPublisher().ice_oneway());
            Log.info("IceStorm: publicando en el topico %s (%s)", topico, proxyGestor);
            return publicador;
        } catch (LocalException | NoSuchTopic | IllegalStateException e) {
            Log.error("IceStorm no disponible (%s): %s", proxyGestor, e.getClass().getSimpleName());
            proximoIntentoMs = System.currentTimeMillis() + reintentoMs;
            return null;
        }
    }
}
