package co.edu.icesi.ami.distribuida.mensajeria;

import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Serializacion binaria compacta de un datagrama para el diario de la cola. */
final class Codec {

    private Codec() {
    }

    static byte[] codificar(Datagrama d) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream(96);
                DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeUTF(d.meterId);
            out.writeUTF(d.transformerId);
            out.writeLong(d.timestampMs);
            out.writeDouble(d.voltageRms);
            out.writeDouble(d.activePower);
            out.writeDouble(d.cumulativeKwh);
            out.writeByte(d.eventCode.value());
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static Datagrama decodificar(byte[] carga) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(carga))) {
            String meter = in.readUTF();
            String transformador = in.readUTF();
            long ts = in.readLong();
            double v = in.readDouble();
            double p = in.readDouble();
            double e = in.readDouble();
            CodigoEvento evento = CodigoEvento.valueOf(in.readByte());
            return new Datagrama(meter, transformador, ts, v, p, e, evento);
        }
    }
}
