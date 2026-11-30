package co.edu.icesi.ami.distribuida.ingesta;

import co.edu.icesi.ami.distribuida.dominio.Lectura;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import java.util.Optional;

/** Reglas de integridad de un datagrama antes de guardarlo. */
public final class ValidadorDatagrama {

    private final CatalogoTopologia catalogo;
    private final double voltajeMax;
    private final double potenciaMaxKw;

    public ValidadorDatagrama(CatalogoTopologia catalogo, double voltajeMax, double potenciaMaxKw) {
        this.catalogo = catalogo;
        this.voltajeMax = voltajeMax;
        this.potenciaMaxKw = potenciaMaxKw;
    }

    /** Devuelve el motivo del rechazo o vacio si la lectura es valida. */
    public Optional<String> validar(Lectura l) {
        if (l.meterId().isBlank()) {
            return Optional.of("meter_id vacio");
        }
        Optional<Medidor> m = catalogo.medidor(l.meterId());
        if (m.isEmpty()) {
            return Optional.of("medidor desconocido: " + l.meterId());
        }
        if (!m.get().transformerId().equals(l.transformerId())) {
            return Optional.of("el medidor " + l.meterId() + " pertenece a " + m.get().transformerId()
                    + ", no a " + l.transformerId());
        }
        if (l.timestamp().toEpochMilli() <= 0) {
            return Optional.of("timestamp invalido");
        }
        if (!Double.isFinite(l.voltajeRms()) || l.voltajeRms() < 0 || l.voltajeRms() > voltajeMax) {
            return Optional.of("voltaje fuera de rango: " + l.voltajeRms());
        }
        if (!Double.isFinite(l.potenciaKw()) || Math.abs(l.potenciaKw()) > potenciaMaxKw) {
            return Optional.of("potencia fuera de rango: " + l.potenciaKw());
        }
        if (!Double.isFinite(l.energiaKwh()) || l.energiaKwh() < 0) {
            return Optional.of("energia acumulada invalida: " + l.energiaKwh());
        }
        return Optional.empty();
    }
}
