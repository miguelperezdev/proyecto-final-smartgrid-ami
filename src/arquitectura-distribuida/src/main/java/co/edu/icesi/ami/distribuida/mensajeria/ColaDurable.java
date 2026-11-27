package co.edu.icesi.ami.distribuida.mensajeria;

import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.Mensaje;
import co.edu.icesi.ami.distribuida.util.Log;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Cola durable con consumidores competitivos (Asynchronous Queuing).
 *
 * <ul>
 * <li>Durable: cada mensaje se escribe en el diario antes de confirmarle al productor; al reiniciar se recupera
 *     lo que no tenia confirmacion de un consumidor.</li>
 * <li>Consumidores competitivos: {@link #tomar} entrega cada mensaje a un solo consumidor y lo deja "en proceso"
 *     hasta que lo confirme, lo rechace o venza el plazo (si el consumidor murio, vuelve a la cola).</li>
 * <li>Cola de mensajes muertos: tras {@code maxReintentos} fallos el mensaje pasa a la cola indicada.</li>
 * </ul>
 * Entrega al menos una vez: un mensaje puede entregarse mas de una vez, por eso los consumidores son idempotentes.
 */
final class ColaDurable implements AutoCloseable {

    /** Mensaje vivo de la cola. */
    private static final class Entrada {
        final long id;
        final Datagrama datagrama;
        final long encoladoMs;
        int intentos;
        long vencimientoMs;

        Entrada(long id, Datagrama d, long encoladoMs, int intentos) {
            this.id = id;
            this.datagrama = d;
            this.encoladoMs = encoladoMs;
            this.intentos = intentos;
        }
    }

    final String nombre;
    private final Path archivo;
    private final Diario diario;
    private final long plazoMs;
    private final int maxReintentos;
    private final int capacidad;
    private final ColaDurable muertos;

    private final Object candado = new Object();
    private final ArrayDeque<Entrada> pendientes = new ArrayDeque<>();
    private final Map<Long, Entrada> enProceso = new LinkedHashMap<>();
    private final AtomicLong ids = new AtomicLong();

    final LongAdder encolados = new LongAdder();
    final LongAdder confirmados = new LongAdder();
    final LongAdder reintentados = new LongAdder();
    final LongAdder muertosTotal = new LongAdder();

    ColaDurable(String nombre, Path directorio, boolean fsync, long plazoMs, int maxReintentos, int capacidad,
            ColaDurable muertos) throws IOException {
        this.nombre = nombre;
        this.plazoMs = plazoMs;
        this.maxReintentos = maxReintentos;
        this.capacidad = capacidad;
        this.muertos = muertos;
        Files.createDirectories(directorio);
        this.archivo = directorio.resolve(nombre + ".log");
        this.diario = new Diario(archivo, fsync, recuperar());
    }

    /**
     * Lee el diario, reescribe solo lo vivo (compactacion) y deja los mensajes pendientes como reentregados.
     * Devuelve los bytes que ocupan los registros del diario compactado.
     */
    private long recuperar() throws IOException {
        long fin = 0;
        Map<Long, Entrada> vivos = new LinkedHashMap<>();
        long maxId = 0;
        if (Files.exists(archivo)) {
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(archivo)))) {
                while (true) {
                    byte tipo;
                    try {
                        tipo = in.readByte();
                    } catch (EOFException finDelArchivo) {
                        break;
                    }
                    if (tipo == 0) {
                        break; // relleno preasignado: no hay mas registros
                    }
                    long id;
                    int largo;
                    byte[] carga;
                    try {
                        id = in.readLong();
                        largo = in.readInt();
                        int crc = in.readInt();
                        if (largo < 0 || largo > 1 << 20) {
                            Log.error("Cola %s: registro danado al final del diario, se ignora", nombre);
                            break;
                        }
                        carga = new byte[largo];
                        in.readFully(carga);
                        if (crc != Diario.crc(tipo, id, carga)) {
                            Log.error("Cola %s: ultimo registro del diario incompleto, se ignora", nombre);
                            break;
                        }
                    } catch (EOFException truncado) {
                        Log.error("Cola %s: ultimo registro del diario incompleto, se ignora", nombre);
                        break;
                    }
                    maxId = Math.max(maxId, id);
                    if (tipo == Diario.ENCOLAR) {
                        vivos.put(id, new Entrada(id, Codec.decodificar(carga), System.currentTimeMillis(), 1));
                    } else if (tipo == Diario.CONFIRMAR) {
                        vivos.remove(id);
                    }
                }
            }
            Path temporal = archivo.resolveSibling(nombre + ".log.tmp");
            Files.deleteIfExists(temporal);
            try (Diario nuevo = new Diario(temporal, false, 0)) {
                for (Entrada e : vivos.values()) {
                    nuevo.agregar(Diario.ENCOLAR, e.id, Codec.codificar(e.datagrama));
                }
                fin = nuevo.tamano();
            }
            Files.move(temporal, archivo, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        ids.set(maxId);
        pendientes.addAll(vivos.values());
        if (!vivos.isEmpty()) {
            Log.info("Cola %s: %d mensajes recuperados del diario", nombre, vivos.size());
        }
        return fin;
    }

    /** Agrega los datagramas al diario y a la cola. Devuelve la secuencia a esperar con {@link #esperarDurable}. */
    long encolar(List<Datagrama> lote) throws IOException {
        synchronized (candado) {
            if (pendientes.size() + enProceso.size() + lote.size() > capacidad) {
                throw new ColaLlenaException(nombre);
            }
        }
        long secuencia = 0;
        long ahora = System.currentTimeMillis();
        List<Entrada> nuevas = new ArrayList<>(lote.size());
        for (Datagrama d : lote) {
            long id = ids.incrementAndGet();
            secuencia = diario.agregar(Diario.ENCOLAR, id, Codec.codificar(d));
            nuevas.add(new Entrada(id, d, ahora, 0));
        }
        synchronized (candado) {
            pendientes.addAll(nuevas);
            candado.notifyAll();
        }
        encolados.add(lote.size());
        return secuencia;
    }

    void esperarDurable(long secuencia) throws IOException {
        diario.esperarDurable(secuencia);
    }

    /** Entrega hasta max mensajes. Si no hay ninguno espera hasta esperaMs. */
    List<Mensaje> tomar(int max, long esperaMs) {
        synchronized (candado) {
            if (pendientes.isEmpty() && esperaMs > 0) {
                long limite = System.currentTimeMillis() + esperaMs;
                long restante = esperaMs;
                while (pendientes.isEmpty() && restante > 0) {
                    try {
                        candado.wait(restante);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    restante = limite - System.currentTimeMillis();
                }
            }
            List<Mensaje> lote = new ArrayList<>(Math.min(max, pendientes.size()));
            long vence = System.currentTimeMillis() + plazoMs;
            while (lote.size() < max && !pendientes.isEmpty()) {
                Entrada e = pendientes.poll();
                e.vencimientoMs = vence;
                enProceso.put(e.id, e);
                lote.add(new Mensaje(e.id, nombre, e.intentos, e.encoladoMs, e.datagrama));
            }
            return lote;
        }
    }

    void confirmar(long[] idsConfirmados) {
        int n = 0;
        synchronized (candado) {
            for (long id : idsConfirmados) {
                if (enProceso.remove(id) != null) {
                    n++;
                    try {
                        diario.agregar(Diario.CONFIRMAR, id, new byte[0]);
                    } catch (IOException e) {
                        // Sin la marca, al reiniciar se reentrega: es seguro porque los consumidores son idempotentes.
                        Log.error("Cola %s: no se pudo escribir la confirmacion de %d: %s", nombre, id, e.getMessage());
                    }
                }
            }
        }
        confirmados.add(n);
    }

    void rechazar(long[] idsRechazados, String motivo) {
        List<Entrada> aMuertos = new ArrayList<>();
        synchronized (candado) {
            for (long id : idsRechazados) {
                Entrada e = enProceso.remove(id);
                if (e != null) {
                    reencolarOMorir(e, aMuertos);
                }
            }
            candado.notifyAll();
        }
        enviarAMuertos(aMuertos, motivo);
    }

    /** Devuelve a la cola los mensajes cuyo consumidor no respondio a tiempo. */
    void recuperarVencidos() {
        List<Entrada> aMuertos = new ArrayList<>();
        long ahora = System.currentTimeMillis();
        synchronized (candado) {
            Iterator<Entrada> it = enProceso.values().iterator();
            while (it.hasNext()) {
                Entrada e = it.next();
                if (e.vencimientoMs <= ahora) {
                    it.remove();
                    reencolarOMorir(e, aMuertos);
                }
            }
            candado.notifyAll();
        }
        enviarAMuertos(aMuertos, "plazo vencido sin confirmacion");
    }

    private void reencolarOMorir(Entrada e, List<Entrada> aMuertos) {
        e.intentos++;
        if (e.intentos >= maxReintentos && muertos != null) {
            aMuertos.add(e);
        } else {
            reintentados.increment();
            pendientes.add(e);
        }
    }

    private void enviarAMuertos(List<Entrada> aMuertos, String motivo) {
        if (aMuertos.isEmpty()) {
            return;
        }
        List<Datagrama> ds = new ArrayList<>();
        long[] idsMuertos = new long[aMuertos.size()];
        for (int i = 0; i < aMuertos.size(); i++) {
            ds.add(aMuertos.get(i).datagrama);
            idsMuertos[i] = aMuertos.get(i).id;
        }
        try {
            long seq = muertos.encolar(ds);
            muertos.esperarDurable(seq);
            synchronized (candado) {
                for (long id : idsMuertos) {
                    diario.agregar(Diario.CONFIRMAR, id, new byte[0]);
                }
            }
            muertosTotal.add(ds.size());
            Log.error("Cola %s: %d mensajes a la cola de mensajes muertos (%s)", nombre, ds.size(), motivo);
        } catch (IOException e) {
            Log.error("Cola %s: no se pudo mover a mensajes muertos: %s", nombre, e.getMessage());
        }
    }

    long pendientes() {
        synchronized (candado) {
            return pendientes.size();
        }
    }

    long enProceso() {
        synchronized (candado) {
            return enProceso.size();
        }
    }

    @Override
    public void close() throws IOException {
        diario.close();
    }

    /** Excepcion interna: la cola alcanzo su capacidad. */
    static final class ColaLlenaException extends IOException {
        private static final long serialVersionUID = 1L;

        ColaLlenaException(String cola) {
            super("cola llena: " + cola);
        }
    }
}
