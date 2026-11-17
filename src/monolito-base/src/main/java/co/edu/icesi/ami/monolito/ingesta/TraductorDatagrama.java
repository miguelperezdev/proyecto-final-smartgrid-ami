package co.edu.icesi.ami.monolito.ingesta;

import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.monolito.dominio.Lectura;
import java.time.Instant;

/** Adapter entre el struct Datagrama de Slice y la Lectura del dominio. */
public final class TraductorDatagrama {

    private TraductorDatagrama() {
    }

    public static Lectura aLectura(Datagrama d) {
        if (d.eventCode == null) {
            throw new IllegalArgumentException("event_code ausente");
        }
        return new Lectura(
                d.meterId == null ? "" : d.meterId.trim(),
                d.transformerId == null ? "" : d.transformerId.trim(),
                Instant.ofEpochMilli(d.timestampMs),
                d.voltageRms,
                d.activePower,
                d.cumulativeKwh,
                aDominio(d.eventCode));
    }

    public static co.edu.icesi.ami.monolito.dominio.CodigoEvento aDominio(CodigoEvento c) {
        return switch (c) {
            case Normal -> co.edu.icesi.ami.monolito.dominio.CodigoEvento.NORMAL;
            case VoltageDip -> co.edu.icesi.ami.monolito.dominio.CodigoEvento.VOLTAGE_DIP;
            case Overload -> co.edu.icesi.ami.monolito.dominio.CodigoEvento.OVERLOAD;
            case LastGasp -> co.edu.icesi.ami.monolito.dominio.CodigoEvento.LAST_GASP;
            case Tamper -> co.edu.icesi.ami.monolito.dominio.CodigoEvento.TAMPER;
        };
    }
}
