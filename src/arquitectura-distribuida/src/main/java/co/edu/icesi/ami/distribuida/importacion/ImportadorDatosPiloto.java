package co.edu.icesi.ami.distribuida.importacion;

import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.persistencia.BaseDatos;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioParticiones;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioTopologia;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.Log;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import org.postgresql.PGConnection;
import org.postgresql.copy.PGCopyOutputStream;

/**
 * ImportadorDatosPiloto de la distribuida: carga una muestra del dataset en PostgreSQL.
 *
 * <ol>
 * <li>Carga la topologia (circuitos, transformadores, medidores y macromedidores) en la base de configuracion.</li>
 * <li>Crea las particiones mensuales de lectura_historica en la base de series.</li>
 * <li>Lee la telemetria (Parquet o CSV) con DuckDB en streaming, traduce los eventos y la escribe con COPY;
 * PostgreSQL enruta cada fila a la particion de su mes.</li>
 * </ol>
 *
 * Nunca escribe en la carpeta de origen: los temporales de DuckDB van a importacion.directorio_temporal.
 */
public final class ImportadorDatosPiloto {

    public record Resumen(long filasCargadas, long rechazadasEvento, long rechazadasMedidor,
            Map<CodigoEvento, Long> porEvento, long duracionMs) {
    }

    private final Configuracion cfg;
    private final BaseDatos bdConfig;
    private final BaseDatos bdSeries;
    private final RepositorioParticiones particiones;
    private final RepositorioTopologia repoTopologia = new RepositorioTopologia();

    public ImportadorDatosPiloto(Configuracion cfg, BaseDatos bdConfig, BaseDatos bdSeries) {
        this.cfg = cfg;
        this.bdConfig = bdConfig;
        this.bdSeries = bdSeries;
        this.particiones = new RepositorioParticiones(cfg.zonaHoraria());
    }

    public CatalogoTopologia importarTopologia(Path origen) throws IOException, SQLException {
        bdConfig.crearEsquema();
        LectorTopologia.Topologia t = LectorTopologia.leer(origen);
        CatalogoTopologia catalogo = new CatalogoTopologia(t.circuitos(), t.transformadores(), t.medidores());
        try (Connection c = bdConfig.nuevaConexion()) {
            c.setAutoCommit(false);
            repoTopologia.guardar(c, t.circuitos(), t.transformadores(), t.medidores());
            c.commit();
        }
        long macros = t.medidores().stream().filter(Medidor::esMacromedidor).count();
        Log.info("Topologia cargada: %d circuitos, %d transformadores, %d medidores de clientes, %d macromedidores",
                t.circuitos().size(), t.transformadores().size(), t.medidores().size() - macros, macros);
        return catalogo;
    }

    /**
     * Carga la telemetria. Si {@code archivoExplicito} es null se busca telemetria.parquet o
     * telemetria_ami_piloto.csv dentro de {@code origen}.
     */
    public Resumen importarTelemetria(Path origen, CatalogoTopologia catalogo, boolean reemplazar,
            Path archivoExplicito) throws IOException, SQLException {
        Path archivo = archivoExplicito != null ? archivoExplicito : archivoTelemetria(origen);
        if (!Files.isRegularFile(archivo)) {
            throw new IOException("No existe " + archivo);
        }
        Log.info("Leyendo telemetria de %s", archivo);

        bdSeries.crearEsquema();
        try (Connection pg = bdSeries.nuevaConexion()) {
            for (String anio : cfg.lista("importacion.anios")) {
                particiones.asegurarAnio(pg, Integer.parseInt(anio));
            }
            long existentes = contar(pg, "SELECT count(*) FROM lectura_historica");
            if (existentes > 0 && !reemplazar) {
                throw new IllegalStateException("lectura_historica ya tiene " + existentes
                        + " filas. Use --reemplazar para vaciarla y cargar de nuevo.");
            }
            nuevaVersionHistorico(pg);
            if (existentes > 0) {
                try (Statement st = pg.createStatement()) {
                    st.execute("TRUNCATE lectura_historica");
                }
                Log.info("lectura_historica vaciada (%d filas)", existentes);
            }

            long inicio = System.nanoTime();
            Resumen r;
            try (Connection duck = abrirDuckDb()) {
                r = copiar(duck, pg, archivo, catalogo, inicio);
            }
            try (Statement st = pg.createStatement()) {
                st.execute("ANALYZE lectura_historica");
            }
            // Se marca antes y despues: una copia hecha durante la carga tambien queda desactualizada.
            nuevaVersionHistorico(pg);
            Log.info("Telemetria cargada: %,d filas en %,d ms (rechazadas: %,d por evento, %,d por medidor)",
                    r.filasCargadas(), r.duracionMs(), r.rechazadasEvento(), r.rechazadasMedidor());
            Log.info("Filas por evento: %s", r.porEvento());
            return r;
        }
    }

    private static void nuevaVersionHistorico(Connection pg) throws SQLException {
        contar(pg, "SELECT nextval('historico_version')");
    }

    /** Conteos de verificacion (seccion "Muestras de trabajo" de AGENTS.md). */
    public void verificar() throws SQLException {
        try (Connection pg = bdSeries.nuevaConexion(); Statement st = pg.createStatement()) {
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*),
                           count(*) FILTER (WHERE meter_id LIKE 'MACRO-%'),
                           count(*) FILTER (WHERE meter_id NOT LIKE 'MACRO-%'),
                           min(ts), max(ts)
                    FROM lectura_historica""")) {
                rs.next();
                Log.info("Verificacion: total %,d | macromedidores %,d | clientes %,d | rango %s a %s",
                        rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getString(5));
            }
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*), min(n), max(n) FROM (
                        SELECT meter_id, count(*) AS n FROM lectura_historica GROUP BY meter_id) x""")) {
                rs.next();
                Log.info("Verificacion: %d identificadores, entre %,d y %,d filas por identificador",
                        rs.getLong(1), rs.getLong(2), rs.getLong(3));
            }
        }
    }

    private Resumen copiar(Connection duck, Connection pg, Path archivo, CatalogoTopologia catalogo, long inicio)
            throws SQLException, IOException {
        String lector = archivo.toString().endsWith(".parquet") ? "read_parquet" : "read_csv_auto";
        String sql = "SELECT meter_id, transformer_id, "
                + "strftime(CAST(\"timestamp\" AS TIMESTAMP), '%Y-%m-%d %H:%M:%S') AS ts, "
                + "voltaje_rms, potencia_activa_kw, energia_acumulada_kwh, codigo_evento "
                + "FROM " + lector + "('" + archivo.toAbsolutePath().toString().replace("'", "''") + "')";

        long cargadas = 0;
        long rechazadasEvento = 0;
        long rechazadasMedidor = 0;
        Map<CodigoEvento, Long> porEvento = new EnumMap<>(CodigoEvento.class);
        Map<String, Long> desconocidos = new HashMap<>();

        PGConnection pgc = pg.unwrap(PGConnection.class);
        String copy = "COPY lectura_historica (meter_id, transformer_id, ts, voltaje_rms, potencia_kw, energia_kwh, "
                + "codigo_evento) FROM STDIN WITH (FORMAT text)";
        int buffer = cfg.entero("importacion.buffer_copy_kb", 1024) * 1024;

        try (Statement st = duck.createStatement(); ResultSet rs = st.executeQuery(sql);
                PGCopyOutputStream salida = new PGCopyOutputStream(pgc, copy, buffer);
                Writer w = new BufferedWriter(new OutputStreamWriter(salida, StandardCharsets.UTF_8), buffer)) {
            StringBuilder fila = new StringBuilder(128);
            while (rs.next()) {
                String meterId = rs.getString(1);
                String codigo = rs.getString(7);
                var evento = MapeoEventosDataset.traducir(codigo);
                if (evento.isEmpty()) {
                    rechazadasEvento++;
                    desconocidos.merge(String.valueOf(codigo), 1L, Long::sum);
                    continue;
                }
                if (catalogo.medidor(meterId).isEmpty()) {
                    rechazadasMedidor++;
                    continue;
                }
                fila.setLength(0);
                fila.append(meterId).append('\t')
                        .append(rs.getString(2)).append('\t')
                        .append(rs.getString(3)).append('\t')
                        .append(rs.getDouble(4)).append('\t')
                        .append(rs.getDouble(5)).append('\t')
                        .append(rs.getDouble(6)).append('\t')
                        .append(evento.get().codigo()).append('\n');
                w.write(fila.toString());
                porEvento.merge(evento.get(), 1L, Long::sum);
                if (++cargadas % 10_000_000 == 0) {
                    Log.info("  %,d filas copiadas (%,d s)", cargadas, (System.nanoTime() - inicio) / 1_000_000_000L);
                }
            }
        }
        if (!desconocidos.isEmpty()) {
            Log.error("Codigos de evento desconocidos en el dataset: %s", desconocidos);
        }
        return new Resumen(cargadas, rechazadasEvento, rechazadasMedidor, porEvento,
                (System.nanoTime() - inicio) / 1_000_000L);
    }

    private Connection abrirDuckDb() throws SQLException, IOException {
        Path temporal = cfg.ruta("importacion.directorio_temporal", "tmp/duckdb").toAbsolutePath();
        Files.createDirectories(temporal);
        Properties p = new Properties();
        // Sin esto DuckDB materializa todo el resultado en memoria antes de entregar la primera fila.
        p.setProperty("jdbc_stream_results", "true");
        Connection duck = DriverManager.getConnection("jdbc:duckdb:", p);
        try (Statement st = duck.createStatement()) {
            st.execute("SET memory_limit = '" + cfg.texto("importacion.memoria_duckdb", "2GB").replace("'", "") + "'");
            st.execute("SET temp_directory = '" + temporal.toString().replace("'", "''") + "'");
        }
        return duck;
    }

    static Path archivoTelemetria(Path origen) throws IOException {
        for (String nombre : new String[] {"telemetria.parquet", "telemetria_ami_piloto.csv", "telemetria.csv"}) {
            Path p = origen.resolve(nombre);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        throw new IOException("No se encontro telemetria.parquet ni telemetria_ami_piloto.csv en " + origen);
    }

    private static long contar(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
