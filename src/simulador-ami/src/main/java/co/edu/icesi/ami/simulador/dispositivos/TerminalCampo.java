package co.edu.icesi.ami.simulador.dispositivos;

import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.simulador.config.ConfiguracionSimulador.Evento;
import java.util.List;
import java.util.Random;

/**
 * Terminal portatil de campo simulada. La cuadrilla visita un medidor de cliente, toma su lectura y la reporta con
 * el contrato R12 por la misma interfaz de recepcion que los medidores, asi que sirve contra las dos
 * implementaciones. El reporte es TAMPER (manipulacion confirmada en sitio) o NORMAL (revision sin novedad).
 * Cada terminal la usa un solo hilo.
 */
public final class TerminalCampo {

    private final String id;
    private final List<DispositivoSimulado> visitables;
    private final double probabilidadTamper;
    private final Random azar;

    public TerminalCampo(String id, List<DispositivoSimulado> dispositivos, double probabilidadTamper, long semilla) {
        this.id = id;
        this.visitables = dispositivos.stream().filter(d -> !d.esMacromedidor()).toList();
        if (visitables.isEmpty()) {
            throw new IllegalArgumentException("No hay medidores de clientes para las terminales de campo");
        }
        if (probabilidadTamper < 0 || probabilidadTamper > 1) {
            throw new IllegalArgumentException("terminales.probabilidad_tamper debe estar entre 0 y 1");
        }
        this.probabilidadTamper = probabilidadTamper;
        this.azar = new Random(semilla);
    }

    public String id() {
        return id;
    }

    /** Visita un medidor al azar y genera el reporte de campo. */
    public Datagrama reportar(long ahoraMs) {
        DispositivoSimulado visitado = visitables.get(azar.nextInt(visitables.size()));
        Evento evento = azar.nextDouble() < probabilidadTamper ? Evento.TAMPER : Evento.NORMAL;
        return visitado.siguiente(evento, ahoraMs, azar);
    }
}
