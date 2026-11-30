package co.edu.icesi.ami.distribuida.ingesta;

import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.Datagrama;

/** Interfaz IPersistReceptor del diagrama: lo que ofrece PersistirDatagramas al IngestWorker. */
public interface IPersistReceptor {

    /** Guarda el lote y devuelve un Ack por datagrama (Aceptado si es nuevo, Duplicado si ya estaba). */
    Ack[] persistir(Datagrama[] lote);
}
