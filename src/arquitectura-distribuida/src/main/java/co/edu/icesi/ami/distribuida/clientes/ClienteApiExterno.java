package co.edu.icesi.ami.distribuida.clientes;

import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.ResumenCorrida;
import co.edu.icesi.ami.distribuida.config.Argumentos;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.util.Log;

/**
 * ClienteApiExterno: un tercero (empresa, regulador) consulta los indicadores de perdidas por el API Gateway.
 * Uso: {@code cliente --anio 2025 [--mes 3] [--todos] [--repetir 2]}; con {@code --ejecutar-balance} (rol ADMIN)
 * lanza el balance anual. Repetir la consulta muestra el efecto de la
 * cache del proxy (la segunda respuesta no llega al MotorPerdidas).
 */
public final class ClienteApiExterno {

    private ClienteApiExterno() {
    }

    public static int ejecutar(Configuracion cfg, Argumentos a) throws Exception {
        int anio = Integer.parseInt(a.opcion("anio", "2025"));
        int mes = Integer.parseInt(a.opcion("mes", "0"));
        int repetir = Integer.parseInt(a.opcion("repetir", "1"));
        boolean soloCriticos = !a.bandera("todos");
        try (ConexionGateway con = new ConexionGateway(cfg, false)) {
            con.iniciarSesion(a.opcion("usuario", cfg.texto("clientes.externo.usuario", "tercero1")),
                    a.opcion("clave", cfg.texto("clientes.externo.clave", "tercero1")));
            if (a.bandera("ejecutar-balance")) {
                return ejecutarBalance(con, anio);
            }
            for (int i = 1; i <= repetir; i++) {
                long t0 = System.nanoTime();
                FilaBalance[] filas = con.gateway.consultarIndicadores(con.token, anio, mes);
                Log.info("Consulta %d: %d filas en %.1f ms", i, filas.length, (System.nanoTime() - t0) / 1e6);
                if (i == repetir) {
                    imprimir(filas, soloCriticos);
                }
            }
        }
        return 0;
    }

    /** Solo ADMIN: lanza el balance anual por el gateway (asincrono) y espera a que termine. */
    private static int ejecutarBalance(ConexionGateway con, int anio) throws Exception {
        long id = con.gateway.ejecutarBalance(con.token, anio);
        Log.info("Balance %d lanzado (corrida %d)", anio, id);
        ResumenCorrida r = con.gateway.estadoBalance(con.token);
        while ("EN_CURSO".equals(r.estado)) {
            Thread.sleep(1000);
            r = con.gateway.estadoBalance(con.token);
        }
        Log.info("Corrida %d %s: %,d filas en %,d ms, %d transformador-mes criticos %s", r.idCorrida, r.estado,
                r.filasLeidas, r.duracionMs, r.criticosTransformador, r.detalle);
        return "TERMINADA".equals(r.estado) ? 0 : 1;
    }

    private static void imprimir(FilaBalance[] filas, boolean soloCriticos) {
        System.out.printf("%-14s %-8s %-10s %-8s %14s %14s %9s %s%n", "NIVEL", "MES", "TRAFO", "CIRCUITO",
                "INYECTADA kWh", "REGISTRADA kWh", "% PERD.", "CLASE");
        for (FilaBalance f : filas) {
            if (soloCriticos && !f.critico) {
                continue;
            }
            System.out.printf("%-14s %d-%02d  %-10s %-8s %,14.1f %,14.1f %8.2f%% %s%n", f.nivel, f.anio, f.mes,
                    f.idTransformador.isEmpty() ? "-" : f.idTransformador, f.circuitId, f.inyectadaKwh,
                    f.registradaKwh, f.porcentaje, f.critico ? "CRITICO" : "NORMAL");
        }
    }
}
