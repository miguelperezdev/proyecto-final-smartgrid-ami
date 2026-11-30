// Contrato R12 compartido por el simulador y las dos implementaciones.
// Es lo unico que comparten: cada modulo genera su propio codigo Java con slice2java.

#pragma once

[["java:package:co.edu.icesi.ami"]]
module contrato
{
    // Codigos de evento del contrato R12. En texto: NORMAL, VOLTAGE_DIP, OVERLOAD, LAST_GASP, TAMPER.
    enum CodigoEvento { Normal, VoltageDip, Overload, LastGasp, Tamper };

    // Datagrama R12.
    // timestampMs: milisegundos desde epoca (UTC). El dataset se interpreta en America/Bogota.
    struct Datagrama
    {
        string meterId;
        string transformerId;
        long timestampMs;
        double voltageRms;
        double activePower;
        double cumulativeKwh;
        CodigoEvento eventCode;
    };
    sequence<Datagrama> LoteDatagramas;

    // Aceptado: se guardo. Duplicado: ya estaba guardado (reintento). Rechazado: invalido.
    enum ResultadoAck { Aceptado, Duplicado, Rechazado };

    struct Ack
    {
        ResultadoAck resultado;
        string detalle;
        long procesadoMs;
    };
    sequence<Ack> LoteAcks;

    // Entrada de todos los datagramas (puerto 9000 en ambas implementaciones).
    // El ACK se responde solo despues de guardar.
    interface IRecepcionDatagramas
    {
        Ack enviar(Datagrama d);
        LoteAcks enviarLote(LoteDatagramas lote);
    };
};
