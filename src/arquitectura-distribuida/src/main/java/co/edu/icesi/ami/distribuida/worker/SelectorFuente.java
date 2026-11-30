package co.edu.icesi.ami.distribuida.worker;

import co.edu.icesi.ami.distribuida.util.Log;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Decide de donde lee el Worker cada corrida: de la copia columnar local si esta configurada y corresponde a la carga
 * actual del historico (se compara con la version que informa el nodo 3); si no, del nodo 3 por IDataReader.
 * Nunca se calcula sobre una copia desactualizada.
 */
public final class SelectorFuente implements AutoCloseable {

    /** Version de la carga del historico en el nodo 3. */
    @FunctionalInterface
    public interface Version {
        long actual() throws IOException;
    }

    private final IPartitionLoader remoto;
    private final Version version;
    private final Path raiz;
    private final boolean columnar;
    private final boolean precargar;
    private AlmacenColumnar abierto;
    private int anioAbierto;
    private long versionAbierta;

    public SelectorFuente(IPartitionLoader remoto, Version version, Path raiz, boolean columnar, boolean precargar) {
        this.remoto = remoto;
        this.version = version;
        this.raiz = raiz;
        this.columnar = columnar;
        this.precargar = precargar;
    }

    public long versionHistorico() throws IOException {
        return version.actual();
    }

    public synchronized IPartitionLoader para(int anio) {
        if (!columnar) {
            return remoto;
        }
        try {
            long actual = versionHistorico();
            if (abierto != null && anioAbierto == anio && versionAbierta == actual) {
                return abierto;
            }
            long guardada = AlmacenColumnar.version(raiz, anio);
            if (guardada != actual) {
                Log.error("Almacen columnar %s en %s: se lee del nodo 3 por IDataReader (lento). "
                        + "Ejecute el comando 'columnar'.", guardada < 0 ? "ausente" : "desactualizado",
                        raiz.toAbsolutePath());
                return remoto;
            }
            abierto = AlmacenColumnar.abrir(raiz, anio, precargar);
            anioAbierto = anio;
            versionAbierta = actual;
            Log.info("Almacen columnar %d abierto: %,d filas%s", anio, abierto.filas(),
                    precargar ? " (precargado en memoria)" : "");
            return abierto;
        } catch (IOException | RuntimeException e) {
            Log.error("No se pudo usar el almacen columnar (%s): se lee del nodo 3", e.getMessage());
            return remoto;
        }
    }

    @Override
    public synchronized void close() {
        if (abierto != null) {
            abierto.close();
            abierto = null;
        }
    }
}
