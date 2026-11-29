package co.edu.icesi.ami.distribuida.worker;

import co.edu.icesi.ami.contrato.RangoMedidor;
import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Copia columnar del historico, local al Worker (nodo 6) y derivada de PostgreSQL (que sigue siendo la fuente de
 * verdad; el Worker la construye leyendo por IDataReader del nodo 3).
 * El balance solo necesita la energia acumulada y el evento de cada lectura, asi que se guardan esas dos columnas,
 * contiguas por medidor, en un archivo por mes que se mapea en memoria.
 *
 * No hay resultados precalculados: el balance recorre todas las lecturas en cada corrida.
 *
 * <pre>
 * archivo mes-MM.col:  int magia | int segmentos | long filas | por segmento: UTF medidor, int filas
 *                      relleno hasta multiplo de 8 | double[filas] energia | byte[filas] evento
 * </pre>
 */
public final class AlmacenColumnar implements IPartitionLoader.CalculaRangos, AutoCloseable {

    private static final int MAGIA = 0x414D4931; // "AMI1"
    private static final int BLOQUE = 4096;
    private static final ByteOrder ORDEN = ByteOrder.BIG_ENDIAN == ByteOrder.nativeOrder()
            ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
    private static final String MANIFIESTO = "manifiesto.properties";

    /** Un mes abierto: las dos columnas mapeadas y donde empieza cada medidor. */
    private record Mes(MappedByteBuffer energia, MappedByteBuffer evento, List<String> medidores, int[] inicio,
            int[] filas) {
    }

    private final Path carpeta;
    private final Mes[] meses = new Mes[13];
    private final int anio;
    private final long filas;

    private AlmacenColumnar(Path carpeta, int anio, long filas) {
        this.carpeta = carpeta;
        this.anio = anio;
        this.filas = filas;
    }

    // ------------------------------------------------------------------ construccion

    /** Columnas de un medidor mientras se construye el mes: bloques para no copiar al crecer. */
    private static final class Columna {
        private final List<double[]> energia = new ArrayList<>();
        private final List<byte[]> evento = new ArrayList<>();
        private int filas;

        void agregar(double e, short codigo) {
            int i = filas % BLOQUE;
            if (i == 0) {
                energia.add(new double[BLOQUE]);
                evento.add(new byte[BLOQUE]);
            }
            energia.get(energia.size() - 1)[i] = e;
            evento.get(evento.size() - 1)[i] = (byte) codigo;
            filas++;
        }
    }

    /**
     * Construye los 12 meses leyendo de {@code origen}. {@code version} identifica la carga del historico de la que
     * sale la copia. El manifiesto se escribe al final: una construccion interrumpida no deja un almacen valido.
     */
    public static long construir(IPartitionLoader origen, Path raiz, int anio, long version, int hilos)
            throws IOException {
        Path carpeta = raiz.resolve(String.valueOf(anio));
        Files.createDirectories(carpeta);
        Files.deleteIfExists(carpeta.resolve(MANIFIESTO));
        ExecutorService ejecutor = Executors.newFixedThreadPool(Math.max(1, hilos));
        long total = 0;
        try {
            List<Future<Long>> pendientes = new ArrayList<>();
            for (int mes = 1; mes <= 12; mes++) {
                int m = mes;
                pendientes.add(ejecutor.submit(() -> construirMes(origen, carpeta, anio, m)));
            }
            for (Future<Long> f : pendientes) {
                total += f.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Construccion interrumpida", e);
        } catch (ExecutionException e) {
            throw new IOException("No se pudo construir el almacen columnar: " + e.getCause(), e.getCause());
        } finally {
            ejecutor.shutdownNow();
        }
        Properties p = new Properties();
        p.setProperty("version", String.valueOf(version));
        p.setProperty("filas", String.valueOf(total));
        Path temporal = carpeta.resolve(MANIFIESTO + ".tmp");
        try (BufferedWriter w = Files.newBufferedWriter(temporal, StandardCharsets.UTF_8)) {
            p.store(w, "Almacen columnar del historico " + anio);
        }
        Files.move(temporal, carpeta.resolve(MANIFIESTO), StandardCopyOption.ATOMIC_MOVE);
        return total;
    }

    private static long construirMes(IPartitionLoader origen, Path carpeta, int anio, int mes) throws IOException {
        Map<String, Columna> columnas = new LinkedHashMap<>();
        long filas = origen.leerParticion(anio, mes, null, (medidor, energia, codigo) ->
                columnas.computeIfAbsent(medidor, k -> new Columna()).agregar(energia, codigo));
        if (filas > Integer.MAX_VALUE / Double.BYTES) {
            throw new IOException("El mes " + mes + " tiene " + filas + " filas: no cabe en un solo mapeo");
        }
        Path temporal = carpeta.resolve(nombre(mes) + ".tmp");
        try (FileChannel canal = FileChannel.open(temporal, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            OutputStream salida = Channels.newOutputStream(canal);
            DataOutputStream cabecera = new DataOutputStream(salida);
            cabecera.writeInt(MAGIA);
            cabecera.writeInt(columnas.size());
            cabecera.writeLong(filas);
            for (Map.Entry<String, Columna> c : columnas.entrySet()) {
                cabecera.writeUTF(c.getKey());
                cabecera.writeInt(c.getValue().filas);
            }
            cabecera.flush();
            canal.position(alinear(canal.position()));
            ByteBuffer buffer = ByteBuffer.allocateDirect(BLOQUE * Double.BYTES).order(ORDEN);
            for (Columna c : columnas.values()) {
                for (int b = 0; b < c.energia.size(); b++) {
                    int n = Math.min(BLOQUE, c.filas - b * BLOQUE);
                    buffer.clear();
                    buffer.asDoubleBuffer().put(c.energia.get(b), 0, n);
                    buffer.limit(n * Double.BYTES);
                    while (buffer.hasRemaining()) {
                        canal.write(buffer);
                    }
                }
            }
            for (Columna c : columnas.values()) {
                for (int b = 0; b < c.evento.size(); b++) {
                    ByteBuffer eventos = ByteBuffer.wrap(c.evento.get(b), 0, Math.min(BLOQUE, c.filas - b * BLOQUE));
                    while (eventos.hasRemaining()) {
                        canal.write(eventos);
                    }
                }
            }
        }
        Files.move(temporal, carpeta.resolve(nombre(mes)), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        return filas;
    }

    private static String nombre(int mes) {
        return String.format("mes-%02d.col", mes);
    }

    private static long alinear(long posicion) {
        return (posicion + 7) & ~7L;
    }

    // ------------------------------------------------------------------ apertura

    /** Version de la carga de la que salio el almacen, o -1 si no existe o esta incompleto. */
    public static long version(Path raiz, int anio) throws IOException {
        Path manifiesto = raiz.resolve(String.valueOf(anio)).resolve(MANIFIESTO);
        if (!Files.isRegularFile(manifiesto)) {
            return -1;
        }
        return Long.parseLong(leer(manifiesto).getProperty("version"));
    }

    private static Properties leer(Path manifiesto) throws IOException {
        Properties p = new Properties();
        try (BufferedReader r = Files.newBufferedReader(manifiesto, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    /** Mapea los 12 meses. Con {@code precargar} deja las paginas en memoria antes de la primera consulta. */
    public static AlmacenColumnar abrir(Path raiz, int anio, boolean precargar) throws IOException {
        Path carpeta = raiz.resolve(String.valueOf(anio));
        long filas = Long.parseLong(leer(carpeta.resolve(MANIFIESTO)).getProperty("filas"));
        AlmacenColumnar almacen = new AlmacenColumnar(carpeta, anio, filas);
        for (int mes = 1; mes <= 12; mes++) {
            almacen.meses[mes] = almacen.abrirMes(mes, precargar);
        }
        return almacen;
    }

    private Mes abrirMes(int mes, boolean precargar) throws IOException {
        Path archivo = carpeta.resolve(nombre(mes));
        try (FileChannel canal = FileChannel.open(archivo, StandardOpenOption.READ)) {
            var cabecera = new java.io.DataInputStream(new java.io.BufferedInputStream(Channels.newInputStream(canal)));
            if (cabecera.readInt() != MAGIA) {
                throw new IOException(archivo + " no es un archivo columnar");
            }
            int segmentos = cabecera.readInt();
            long total = cabecera.readLong();
            long bytesCabecera = 16;
            List<String> medidores = new ArrayList<>(segmentos);
            int[] inicio = new int[segmentos];
            int[] cantidad = new int[segmentos];
            int acumulado = 0;
            for (int i = 0; i < segmentos; i++) {
                String medidor = cabecera.readUTF();
                medidores.add(medidor);
                cantidad[i] = cabecera.readInt();
                inicio[i] = acumulado;
                acumulado += cantidad[i];
                bytesCabecera += 2 + medidor.getBytes(StandardCharsets.UTF_8).length + 4;
            }
            long desde = alinear(bytesCabecera);
            if (acumulado != total || canal.size() != desde + total * (Double.BYTES + 1)) {
                throw new IOException(archivo + " esta incompleto o corrupto");
            }
            MappedByteBuffer energia = canal.map(FileChannel.MapMode.READ_ONLY, desde, total * Double.BYTES);
            MappedByteBuffer evento = canal.map(FileChannel.MapMode.READ_ONLY, desde + total * Double.BYTES, total);
            if (precargar) {
                energia.load();
                evento.load();
            }
            return new Mes(energia, evento, medidores, inicio, cantidad);
        }
    }

    public long filas() {
        return filas;
    }

    // ------------------------------------------------------------------ lectura

    /** Minimo, maximo y alarmas de manipulacion de cada medidor pedido en un mes (todos si la coleccion es vacia). */
    @Override
    public List<RangoMedidor> rangos(int pedido, int mes, Collection<String> medidores) {
        comprobarAnio(pedido);
        Mes m = meses[mes];
        Set<String> filtro = filtro(medidores);
        List<RangoMedidor> lista = new ArrayList<>();
        for (int s = 0; s < m.medidores().size(); s++) {
            if (filtro == null || filtro.contains(m.medidores().get(s))) {
                lista.add(recorrer(m, s, mes));
            }
        }
        return lista;
    }

    private static Set<String> filtro(Collection<String> medidores) {
        if (medidores == null || medidores.isEmpty()) {
            return null;
        }
        return medidores instanceof Set<String> conjunto ? conjunto : new HashSet<>(medidores);
    }

    /** Nucleo del calculo: minimo, maximo y alarmas de manipulacion de todas las lecturas del segmento. */
    private static RangoMedidor recorrer(Mes m, int s, int mes) {
        int n = m.filas()[s];
        int base = m.inicio()[s];
        DoubleBuffer energia = m.energia().slice(base * Double.BYTES, n * Double.BYTES).order(ORDEN).asDoubleBuffer();
        ByteBuffer evento = m.evento().slice(base, n);
        double[] valores = new double[Math.min(BLOQUE, n)];
        byte[] codigos = new byte[valores.length];
        byte tamper = (byte) CodigoEvento.TAMPER.codigo();
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        int alarmas = 0;
        for (int restantes = n; restantes > 0;) {
            int k = Math.min(valores.length, restantes);
            energia.get(valores, 0, k);
            evento.get(codigos, 0, k);
            for (int i = 0; i < k; i++) {
                double v = valores[i];
                if (v < min) {
                    min = v;
                }
                if (v > max) {
                    max = v;
                }
            }
            for (int i = 0; i < k; i++) {
                if (codigos[i] == tamper) {
                    alarmas++;
                }
            }
            restantes -= k;
        }
        return new RangoMedidor(m.medidores().get(s), mes, min, max, n, alarmas);
    }

    @Override
    public long leerParticion(int pedido, int mes, Collection<String> medidores, ReceptorFilas receptor) {
        comprobarAnio(pedido);
        Mes m = meses[mes];
        Set<String> filtro = filtro(medidores);
        ByteBuffer energia = m.energia().duplicate().order(ORDEN);
        long leidas = 0;
        for (int s = 0; s < m.medidores().size(); s++) {
            String medidor = m.medidores().get(s);
            if (filtro != null && !filtro.contains(medidor)) {
                continue;
            }
            for (int i = m.inicio()[s]; i < m.inicio()[s] + m.filas()[s]; i++) {
                receptor.fila(medidor, energia.getDouble(i * Double.BYTES), m.evento().get(i));
                leidas++;
            }
        }
        return leidas;
    }

    private void comprobarAnio(int pedido) {
        if (pedido != anio) {
            throw new IllegalArgumentException("El almacen abierto es del anio " + anio + ", no " + pedido);
        }
    }

    @Override
    public void close() {
        java.util.Arrays.fill(meses, null); // el mapeo se libera con el recolector
    }
}
