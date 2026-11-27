package co.edu.icesi.ami.distribuida.persistencia;

import co.edu.icesi.ami.distribuida.dominio.Lectura;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Repository de lecturas en tiempo real. La telemetria historica se carga con COPY en el importador. */
public final class RepositorioLecturas {

    /** Inserta el lote con una sola sentencia (unnest). Devuelve las claves "meterId|tsMs" que eran nuevas. */
    private static final String INSERTAR_LOTE = """
            INSERT INTO lectura_tiempo_real
                (meter_id, transformer_id, ts, voltaje_rms, potencia_kw, energia_kwh, codigo_evento)
            SELECT m, t, TIMESTAMPTZ 'epoch' + ms * INTERVAL '1 millisecond', v, p, e, c
            FROM unnest(?::text[], ?::text[], ?::bigint[], ?::real[], ?::real[], ?::float8[], ?::smallint[])
                AS x(m, t, ms, v, p, e, c)
            ON CONFLICT (meter_id, ts) DO NOTHING
            RETURNING meter_id, ts""";

    public static String clave(String meterId, long tsMs) {
        return meterId + "|" + tsMs;
    }

    public Set<String> insertarLote(Connection c, List<Lectura> lecturas) throws SQLException {
        int n = lecturas.size();
        String[] medidores = new String[n];
        String[] transformadores = new String[n];
        Long[] tiempos = new Long[n];
        Float[] voltajes = new Float[n];
        Float[] potencias = new Float[n];
        Double[] energias = new Double[n];
        Short[] eventos = new Short[n];
        for (int i = 0; i < n; i++) {
            Lectura l = lecturas.get(i);
            medidores[i] = l.meterId();
            transformadores[i] = l.transformerId();
            tiempos[i] = l.timestamp().toEpochMilli();
            voltajes[i] = (float) l.voltajeRms();
            potencias[i] = (float) l.potenciaKw();
            energias[i] = l.energiaKwh();
            eventos[i] = l.evento().codigo();
        }
        Set<String> nuevas = new HashSet<>();
        try (PreparedStatement ps = c.prepareStatement(INSERTAR_LOTE)) {
            ps.setArray(1, c.createArrayOf("text", medidores));
            ps.setArray(2, c.createArrayOf("text", transformadores));
            ps.setArray(3, c.createArrayOf("bigint", tiempos));
            ps.setArray(4, c.createArrayOf("float4", voltajes));
            ps.setArray(5, c.createArrayOf("float4", potencias));
            ps.setArray(6, c.createArrayOf("float8", energias));
            ps.setArray(7, c.createArrayOf("int2", eventos));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    nuevas.add(clave(rs.getString(1), rs.getObject(2, OffsetDateTime.class).toInstant().toEpochMilli()));
                }
            }
        }
        return nuevas;
    }
}
