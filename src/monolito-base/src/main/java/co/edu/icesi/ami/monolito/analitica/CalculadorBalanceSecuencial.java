package co.edu.icesi.ami.monolito.analitica;

import co.edu.icesi.ami.monolito.dominio.BalanceCircuito;
import co.edu.icesi.ami.monolito.dominio.BalanceMensual;
import co.edu.icesi.ami.monolito.dominio.CodigoEvento;
import co.edu.icesi.ami.monolito.persistencia.BaseDatos;
import co.edu.icesi.ami.monolito.persistencia.RepositorioBalance;
import co.edu.icesi.ami.monolito.topologia.CatalogoTopologia;
import co.edu.icesi.ami.monolito.util.Log;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

/**
 * Balance energetico anual del monolito: un hilo recorre toda la tabla historica una sola vez.
 *
 * El calculo se hace en Java y no con GROUP BY en SQL porque PostgreSQL paraleliza las agregaciones por su
 * cuenta; eso mezclaria paralelismo dentro de la linea base secuencial. Por la misma razon la sesion fija
 * max_parallel_workers_per_gather = 0.
 */
public final class CalculadorBalanceSecuencial {

    public record Resultado(long idCorrida, List<BalanceMensual> balances, List<BalanceCircuito> circuitos,
            long filasLeidas, long duracionMs) {
    }

    private final BaseDatos bd;
    private final CatalogoTopologia catalogo;
    private final EstrategiaClasificacion estrategia;
    private final int fetchSize;
    private final String implementacion;
    private final RepositorioBalance repo = new RepositorioBalance();

    public CalculadorBalanceSecuencial(BaseDatos bd, CatalogoTopologia catalogo, EstrategiaClasificacion estrategia,
            int fetchSize, String implementacion) {
        this.bd = bd;
        this.catalogo = catalogo;
        this.estrategia = estrategia;
        this.fetchSize = fetchSize;
        this.implementacion = implementacion;
    }

    public Resultado ejecutar(Integer anio) throws SQLException {
        Instant inicio = Instant.now();
        long t0 = System.nanoTime();
        AcumuladorBalance acumulador = new AcumuladorBalance(catalogo);

        try (Connection c = bd.nuevaConexion()) {
            long id = repo.crearCorrida(c, implementacion, estrategia.nombre(), estrategia.umbralPct(), anio, inicio);
            c.setAutoCommit(false); // necesario para que PostgreSQL entregue el resultado por cursor
            try (Statement st = c.createStatement()) {
                st.execute("SET max_parallel_workers_per_gather = 0");
            }
            String sql = "SELECT meter_id, EXTRACT(YEAR FROM ts)::int, EXTRACT(MONTH FROM ts)::int, energia_kwh, "
                    + "codigo_evento FROM lectura_historica"
                    + (anio == null ? "" : " WHERE ts >= make_timestamptz(?, 1, 1, 0, 0, 0) "
                            + "AND ts < make_timestamptz(?, 1, 1, 0, 0, 0)");
            try (PreparedStatement ps = c.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY,
                    ResultSet.CONCUR_READ_ONLY)) {
                ps.setFetchSize(fetchSize);
                if (anio != null) {
                    ps.setInt(1, anio);
                    ps.setInt(2, anio + 1);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        acumulador.registrar(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getDouble(4),
                                CodigoEvento.desdeCodigo(rs.getShort(5)));
                        if (acumulador.filas() % 10_000_000 == 0) {
                            Log.info("  %,d filas recorridas (%,d s)", acumulador.filas(),
                                    (System.nanoTime() - t0) / 1_000_000_000L);
                        }
                    }
                }
            }
            c.commit();

            List<BalanceMensual> balances = acumulador.balancesPorTransformador(estrategia);
            List<BalanceCircuito> circuitos = AcumuladorBalance.agregarPorCircuito(balances, estrategia.umbralPct());
            long duracionMs = (System.nanoTime() - t0) / 1_000_000L;

            repo.guardar(c, id, balances, circuitos);
            repo.finalizarCorrida(c, id, Instant.now(), acumulador.filas(), duracionMs);
            c.commit();
            if (acumulador.filasMedidorDesconocido() > 0) {
                Log.error("%d identificadores de la telemetria no estan en la topologia",
                        acumulador.filasMedidorDesconocido());
            }
            return new Resultado(id, balances, circuitos, acumulador.filas(), duracionMs);
        }
    }
}
