package co.edu.icesi.ami.distribuida.ingesta;

import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;

/**
 * Componente PersistirDatagramas (interfaz IPersistReceptor): entrega un lote de datagramas a RepositorioAMI.
 * El almacen es idempotente por (meter_id, timestamp), asi que guardar dos veces el mismo datagrama es seguro.
 */
public final class PersistirDatagramas implements IPersistReceptor {

    private final ITimeSeriesStorePrx almacen;

    public PersistirDatagramas(ITimeSeriesStorePrx almacen) {
        this.almacen = almacen;
    }

    @Override
    public Ack[] persistir(Datagrama[] lote) {
        return almacen.guardarLecturas(lote);
    }
}
