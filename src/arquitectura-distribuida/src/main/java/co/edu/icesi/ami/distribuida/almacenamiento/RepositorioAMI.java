package co.edu.icesi.ami.distribuida.almacenamiento;

import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.AlarmaDto;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.EstadoAlarma;
import co.edu.icesi.ami.contrato.EstadoTransformador;
import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.ITimeSeriesStore;
import co.edu.icesi.ami.contrato.ResultadoAck;
import co.edu.icesi.ami.contrato.ResumenCorrida;
import co.edu.icesi.ami.distribuida.contrato.Convertidores;
import co.edu.icesi.ami.distribuida.dominio.Alarma;
import co.edu.icesi.ami.distribuida.dominio.BalanceCircuito;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Lectura;
import co.edu.icesi.ami.distribuida.persistencia.BaseDatos;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioAlarmas;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioBalance;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioEstado;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioLecturas;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Componente RepositorioAMI del nodo 3 (ITimeSeriesStore): series de tiempo, alarmas, estado y balance.
 * Es la capa de persistencia (modelo del MVC): solo guarda y consulta, no decide nada del negocio.
 *
 * Cada hilo del pool de Ice usa su propia conexion transaccional; ante un error se descarta para abrir otra sana.
 * Una excepcion de SQL llega al llamador como UnknownException de Ice: el emisor no recibe respuesta y reintenta.
 */
public final class RepositorioAMI implements ITimeSeriesStore {

    private final BaseDatos bd;
    private final CatalogoTopologia catalogo;
    private final String implementacion;
    private final RepositorioLecturas lecturas = new RepositorioLecturas();
    private final RepositorioAlarmas alarmas = new RepositorioAlarmas();
    private final RepositorioEstado estados = new RepositorioEstado();
    private final RepositorioBalance balances = new RepositorioBalance();

    public RepositorioAMI(BaseDatos bd, CatalogoTopologia catalogo, String implementacion) {
        this.bd = bd;
        this.catalogo = catalogo;
        this.implementacion = implementacion;
    }

    @FunctionalInterface
    private interface Operacion<T> {
        T ejecutar(Connection c) throws SQLException;
    }

    private <T> T transaccion(Operacion<T> operacion) {
        try {
            Connection c = bd.conexionDelHilo();
            try {
                T resultado = operacion.ejecutar(c);
                c.commit();
                return resultado;
            } catch (SQLException | RuntimeException e) {
                try {
                    c.rollback();
                } catch (SQLException ignorada) {
                    // la conexion se descarta abajo
                }
                bd.descartarConexionDelHilo();
                throw e;
            }
        } catch (SQLException e) {
            Log.error("RepositorioAMI: %s", e.getMessage());
            throw new IllegalStateException("Fallo de base de datos: " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ lecturas y alarmas

    @Override
    public Ack[] guardarLecturas(Datagrama[] lote, Current current) {
        List<Lectura> lista = new ArrayList<>(lote.length);
        for (Datagrama d : lote) {
            lista.add(Convertidores.aLectura(d));
        }
        Set<String> nuevas = transaccion(c -> lecturas.insertarLote(c, lista));
        long ahora = System.currentTimeMillis();
        Ack[] acks = new Ack[lote.length];
        for (int i = 0; i < lote.length; i++) {
            boolean nueva = nuevas.remove(RepositorioLecturas.clave(lista.get(i).meterId(),
                    lista.get(i).timestamp().toEpochMilli()));
            acks[i] = new Ack(nueva ? ResultadoAck.Aceptado : ResultadoAck.Duplicado, "", ahora);
        }
        return acks;
    }

    @Override
    public boolean abrirAlarma(Datagrama d, String circuitId, Current current) {
        Lectura l = Convertidores.aLectura(d);
        return transaccion(c -> alarmas.abrir(c, l, circuitId));
    }

    @Override
    public void guardarEstados(EstadoTransformador[] lista, Current current) {
        transaccion(c -> {
            for (EstadoTransformador e : lista) {
                estados.guardar(c, Convertidores.aDominio(e));
            }
            return null;
        });
    }

    @Override
    public EstadoTransformador[] cargarEstados(Current current) {
        List<co.edu.icesi.ami.distribuida.dominio.EstadoTransformador> guardados = transaccion(estados::cargarTodos);
        return guardados.stream()
                .map(e -> Convertidores.aDto(e, zonaDe(e.circuitId())))
                .toArray(EstadoTransformador[]::new);
    }

    private String zonaDe(String circuitId) {
        return catalogo.circuito(circuitId).map(c -> c.zona()).orElse("");
    }

    @Override
    public AlarmaDto[] alarmasPendientes(String[] circuitos, int limite, Current current) {
        List<Alarma> lista = transaccion(c -> alarmas.pendientes(c, List.of(circuitos), limite));
        return lista.stream().map(Convertidores::aDto).toArray(AlarmaDto[]::new);
    }

    @Override
    public AlarmaDto buscarAlarma(long id, Current current) {
        Optional<Alarma> a = transaccion(c -> alarmas.buscar(c, id));
        return a.map(Convertidores::aDto).orElseGet(() -> new AlarmaDto(0, "", "", "", 0,
                co.edu.icesi.ami.contrato.CodigoEvento.Normal, EstadoAlarma.Abierta, 0, 0));
    }

    @Override
    public boolean cambiarEstadoAlarma(long id, EstadoAlarma esperado, EstadoAlarma nuevo, Current current) {
        return transaccion(c -> alarmas.cambiarEstadoSi(c, id, Convertidores.aDominio(esperado),
                Convertidores.aDominio(nuevo)));
    }

    // ------------------------------------------------------------------ balance

    @Override
    public long crearCorrida(String implementacionEjecutora, String estrategia, double umbralPct, int anio,
            Current current) {
        String impl = implementacionEjecutora == null || implementacionEjecutora.isBlank() ? implementacion
                : implementacionEjecutora;
        return transaccion(c -> balances.crearCorrida(c, impl, estrategia, umbralPct, anio == 0 ? null : anio,
                Instant.now()));
    }

    @Override
    public void guardarBalance(long idCorrida, FilaBalance[] filas, Current current) {
        List<BalanceMensual> bs = new ArrayList<>();
        List<BalanceCircuito> cs = new ArrayList<>();
        for (FilaBalance f : filas) {
            if ("CIRCUITO".equals(f.nivel)) {
                cs.add(Convertidores.aBalanceCircuito(f));
            } else {
                bs.add(Convertidores.aBalance(f));
            }
        }
        transaccion(c -> {
            balances.guardar(c, idCorrida, bs, cs);
            return null;
        });
    }

    @Override
    public void finalizarCorrida(long idCorrida, long filasLeidas, long duracionMs, Current current) {
        transaccion(c -> {
            balances.finalizarCorrida(c, idCorrida, Instant.now(), filasLeidas, duracionMs);
            return null;
        });
    }

    @Override
    public ResumenCorrida ultimaCorrida(Current current) {
        return transaccion(c -> {
            OptionalLong id = balances.ultimaCorridaDe(c, 0);
            if (id.isEmpty()) {
                return new ResumenCorrida(0, "", "SIN_CORRIDAS", "", 0, 0, 0, 0, 0, 0, 0, "");
            }
            return balances.resumen(c, id.getAsLong()).map(r -> new ResumenCorrida(r.idCorrida(), r.implementacion(),
                    "TERMINADA", r.estrategia(), r.umbralPct(), r.anio(), r.filasLeidas(), r.duracionMs(), 0,
                    r.criticosTransformador(), r.criticosCircuito(), "")).orElseThrow();
        });
    }

    @Override
    public FilaBalance[] consultarBalance(int anio, int mes, Current current) {
        return transaccion(c -> {
            OptionalLong id = balances.ultimaCorridaDe(c, anio);
            List<FilaBalance> filas = new ArrayList<>();
            if (id.isPresent()) {
                for (BalanceMensual b : balances.balances(c, id.getAsLong())) {
                    if ((anio == 0 || b.anio() == anio) && (mes == 0 || b.mes() == mes)) {
                        filas.add(Convertidores.aFila(b));
                    }
                }
                for (BalanceCircuito b : balances.circuitos(c, id.getAsLong())) {
                    if ((anio == 0 || b.anio() == anio) && (mes == 0 || b.mes() == mes)) {
                        filas.add(Convertidores.aFila(b));
                    }
                }
            }
            return filas.toArray(new FilaBalance[0]);
        });
    }
}
