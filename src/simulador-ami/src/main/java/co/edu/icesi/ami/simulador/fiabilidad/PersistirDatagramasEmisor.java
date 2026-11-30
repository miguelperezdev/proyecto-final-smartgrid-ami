package co.edu.icesi.ami.simulador.fiabilidad;

import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32C;

/**
 * Componente PersistirDatagramasEmisor: diario de texto en el disco del emisor. Cada linea es
 * {@code tipo TAB campos... TAB crc}, con tipo G (guardado), C (confirmado), R (rechazado) o A (apartado).
 *
 * Solo el guardado hace fsync. Si una marca de confirmado se pierde en una caida, el datagrama se reenvia y el
 * destino responde Duplicado, porque conserva su (meter_id, timestamp). Al abrir se compacta: quedan solo los
 * pendientes. Un candado de archivo impide que dos procesos usen el mismo diario.
 */
public final class PersistirDatagramasEmisor implements IPersistEmisor {

    private static final class Pendiente {
        final Datagrama datagrama;
        int rechazos;

        Pendiente(Datagrama datagrama, int rechazos) {
            this.datagrama = datagrama;
            this.rechazos = rechazos;
        }
    }

    private final Path archivo;
    private final Path rechazados;
    private final int maxRechazos;
    private final Map<String, Pendiente> pendientes = new LinkedHashMap<>();
    private final FileChannel canalCandado;
    private final FileLock candado;
    private final FileChannel canal;

    public PersistirDatagramasEmisor(Path archivo, int maxRechazos) throws IOException {
        this.archivo = archivo.toAbsolutePath();
        this.rechazados = this.archivo.resolveSibling(archivo.getFileName() + ".rechazados");
        this.maxRechazos = maxRechazos;
        Files.createDirectories(this.archivo.getParent());
        this.canalCandado = FileChannel.open(this.archivo.resolveSibling(archivo.getFileName() + ".lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock tomado;
        try {
            tomado = canalCandado.tryLock();
        } catch (OverlappingFileLockException e) {
            tomado = null;
        }
        if (tomado == null) {
            canalCandado.close();
            throw new IOException("Otro simulador esta usando el diario " + this.archivo);
        }
        this.candado = tomado;
        recuperar();
        this.canal = FileChannel.open(this.archivo, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
    }

    private void recuperar() throws IOException {
        if (Files.exists(archivo)) {
            for (String linea : Files.readString(archivo, StandardCharsets.UTF_8).split("\n")) {
                String[] c = validar(linea);
                if (c == null) {
                    continue; // linea cortada por una caida o danada: nunca llego a enviarse como guardada
                }
                switch (c[0]) {
                    case "G" -> {
                        Datagrama d = new Datagrama(c[1], c[2], Long.parseLong(c[3]), Double.parseDouble(c[4]),
                                Double.parseDouble(c[5]), Double.parseDouble(c[6]),
                                CodigoEvento.valueOf(c[7]));
                        pendientes.put(clave(d), new Pendiente(d, Integer.parseInt(c[8])));
                    }
                    case "C", "A" -> pendientes.remove(c[1] + "|" + c[2]);
                    case "R" -> {
                        Pendiente p = pendientes.get(c[1] + "|" + c[2]);
                        if (p != null) {
                            p.rechazos++;
                        }
                    }
                    default -> {
                        // tipo desconocido: se ignora
                    }
                }
            }
        }
        Path temporal = archivo.resolveSibling(archivo.getFileName() + ".tmp");
        StringBuilder compacto = new StringBuilder();
        pendientes.values().forEach(p -> compacto.append(lineaGuardado(p.datagrama, p.rechazos)));
        try (FileChannel nuevo = FileChannel.open(temporal, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            escribir(nuevo, compacto.toString());
            nuevo.force(true);
        }
        Files.move(temporal, archivo, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        sincronizarCarpeta();
    }

    /**
     * Sin esto, tras un corte de energia podria no existir la entrada del archivo recien creado. Windows no deja
     * abrir una carpeta como canal, asi que alli se omite; en los demas sistemas el error se propaga.
     */
    private void sincronizarCarpeta() throws IOException {
        try (FileChannel carpeta = FileChannel.open(archivo.getParent(), StandardOpenOption.READ)) {
            carpeta.force(true);
        } catch (IOException e) {
            if (!System.getProperty("os.name", "").startsWith("Windows")) {
                throw e;
            }
        }
    }

    private static String clave(Datagrama d) {
        return d.meterId + "|" + d.timestampMs;
    }

    private static String lineaGuardado(Datagrama d, int rechazos) {
        return linea("G", d.meterId, d.transformerId, Long.toString(d.timestampMs), Double.toString(d.voltageRms),
                Double.toString(d.activePower), Double.toString(d.cumulativeKwh), d.eventCode.name(),
                Integer.toString(rechazos));
    }

    private static String linea(String... campos) {
        String cuerpo = String.join("\t", campos);
        return cuerpo + "\t" + crc(cuerpo) + "\n";
    }

    private static long crc(String texto) {
        CRC32C crc = new CRC32C();
        crc.update(texto.getBytes(StandardCharsets.UTF_8));
        return crc.getValue();
    }

    private static String[] validar(String linea) {
        int corte = linea.lastIndexOf('\t');
        if (corte < 0 || !linea.substring(corte + 1).equals(Long.toString(crc(linea.substring(0, corte))))) {
            return null;
        }
        return linea.substring(0, corte).split("\t", -1);
    }

    private static void escribir(FileChannel destino, String texto) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(texto.getBytes(StandardCharsets.UTF_8));
        while (b.hasRemaining()) {
            destino.write(b);
        }
    }

    @Override
    public synchronized void guardar(List<Datagrama> datagramas) throws IOException {
        StringBuilder texto = new StringBuilder();
        datagramas.forEach(d -> texto.append(lineaGuardado(d, 0)));
        escribir(canal, texto.toString());
        canal.force(false);
        datagramas.forEach(d -> pendientes.put(clave(d), new Pendiente(d, 0)));
    }

    @Override
    public synchronized void confirmar(Datagrama d) throws IOException {
        if (pendientes.remove(clave(d)) != null) {
            escribir(canal, linea("C", d.meterId, Long.toString(d.timestampMs)));
        }
    }

    @Override
    public synchronized boolean rechazar(Datagrama d, String motivo) throws IOException {
        Pendiente p = pendientes.get(clave(d));
        if (p == null) {
            return false;
        }
        if (++p.rechazos < maxRechazos) {
            escribir(canal, linea("R", d.meterId, Long.toString(d.timestampMs)));
            return false;
        }
        // Primero queda copia en el archivo de rechazados y despues se saca de pendientes: nunca se pierde.
        try (FileChannel aparte = FileChannel.open(rechazados, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.APPEND)) {
            escribir(aparte, lineaGuardado(p.datagrama, p.rechazos).strip() + "\t"
                    + String.valueOf(motivo).replaceAll("\\s+", " ") + "\n");
            aparte.force(true);
        }
        escribir(canal, linea("A", d.meterId, Long.toString(d.timestampMs)));
        pendientes.remove(clave(d));
        return true;
    }

    @Override
    public synchronized List<Datagrama> pendientes() {
        List<Datagrama> lista = new ArrayList<>();
        pendientes.values().forEach(p -> lista.add(p.datagrama));
        return lista;
    }

    @Override
    public synchronized void close() throws IOException {
        try {
            if (canal.isOpen()) {
                canal.force(false);
                canal.close();
            }
        } finally {
            if (candado.isValid()) {
                candado.release();
            }
            canalCandado.close();
        }
    }
}
