package co.edu.icesi.ami.distribuida.mensajeria;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.zip.CRC32C;

/**
 * Diario en disco de una cola (write-ahead log). Un registro es: tipo (1 byte), id (8), longitud (4), CRC32C (4) y
 * carga.
 *
 * El archivo se preasigna con ceros en tramos: asi cada fsync solo escribe datos y no tiene que actualizar el tamano
 * del archivo en los metadatos, que era la mayor parte de la latencia del ACK. El final del diario es el primer
 * registro de tipo 0 o con CRC incorrecto (una escritura cortada por una caida, que nunca se habia confirmado).
 *
 * Durabilidad con confirmacion en grupo (group commit): varios productores escriben y esperan; el primero que
 * espera hace el fsync de todo lo escrito hasta ese momento y despierta a los demas. Un solo fsync cubre muchos
 * mensajes, asi que la durabilidad no limita el throughput a una escritura por mensaje.
 */
final class Diario implements AutoCloseable {

    static final byte ENCOLAR = 1;
    static final byte CONFIRMAR = 2;
    static final int CABECERA = 17;
    private static final int TRAMO = 32 << 20;

    private final FileChannel canal;
    private final boolean fsync;
    private final Object candado = new Object();
    private long posicion;
    private long asignado;
    private long escritos;
    private long sincronizados;
    private boolean sincronizando;
    private boolean cerrado;

    /** Abre el diario para escribir a partir de {@code fin}, el tamano de los registros validos que ya tiene. */
    Diario(Path archivo, boolean fsync, long fin) throws IOException {
        this.canal = FileChannel.open(archivo, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        this.fsync = fsync;
        this.posicion = fin;
        this.asignado = canal.size();
        asignar(fin + 1);
    }

    /** Garantiza que el archivo tenga al menos {@code hasta} bytes ya escritos en disco. */
    private void asignar(long hasta) throws IOException {
        if (hasta <= asignado) {
            return;
        }
        ByteBuffer ceros = ByteBuffer.allocateDirect(1 << 20);
        long objetivo = asignado;
        while (objetivo < hasta) {
            objetivo += TRAMO;
        }
        for (long p = asignado; p < objetivo;) {
            ceros.clear().limit((int) Math.min(ceros.capacity(), objetivo - p));
            p += canal.write(ceros, p);
        }
        canal.force(true);
        asignado = objetivo;
    }

    static int crc(byte tipo, long id, byte[] carga) {
        CRC32C crc = new CRC32C();
        crc.update(ByteBuffer.allocate(13).put(tipo).putLong(id).putInt(carga.length).flip());
        crc.update(carga);
        return (int) crc.getValue();
    }

    /** Escribe un registro y devuelve su numero de secuencia (para esperarDurable). */
    long agregar(byte tipo, long id, byte[] carga) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(CABECERA + carga.length);
        b.put(tipo).putLong(id).putInt(carga.length).putInt(crc(tipo, id, carga)).put(carga).flip();
        synchronized (candado) {
            asignar(posicion + b.remaining());
            while (b.hasRemaining()) {
                posicion += canal.write(b, posicion);
            }
            return ++escritos;
        }
    }

    /** Bytes ocupados por registros (sin el relleno preasignado). */
    long tamano() {
        synchronized (candado) {
            return posicion;
        }
    }

    /** Bloquea hasta que el registro con esa secuencia este en disco (fsync). */
    void esperarDurable(long secuencia) throws IOException {
        if (!fsync) {
            return;
        }
        while (true) {
            long objetivo;
            synchronized (candado) {
                while (sincronizados < secuencia && sincronizando && !cerrado) {
                    try {
                        candado.wait(50);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrumpido esperando la durabilidad", e);
                    }
                }
                if (sincronizados >= secuencia || cerrado) {
                    return;
                }
                sincronizando = true;
                objetivo = escritos;
            }
            try {
                // El fsync va fuera del candado: los demas productores siguen escribiendo y quedan cubiertos
                // por el siguiente fsync.
                canal.force(false);
            } finally {
                synchronized (candado) {
                    sincronizados = Math.max(sincronizados, objetivo);
                    sincronizando = false;
                    candado.notifyAll();
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        synchronized (candado) {
            cerrado = true;
            if (canal.isOpen()) {
                canal.force(false);
                canal.close();
            }
            candado.notifyAll();
        }
    }
}
