package co.edu.icesi.ami.distribuida.clientes;

import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.OperacionInvalida;
import co.edu.icesi.ami.contrato.ReporteCampo;
import co.edu.icesi.ami.contrato.ResultadoAck;
import co.edu.icesi.ami.distribuida.config.Argumentos;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.LocalException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Terminal movil de campo (TerminalCampo + GestorReporteCampo). Reporta un evento de campo al COD por el
 * API Gateway. Guardar y reenviar (store-and-forward): el reporte se escribe en un diario local antes de enviarlo
 * y solo se borra cuando el COD lo confirma; sin cobertura queda pendiente y se reenvia despues.
 *
 * <pre>
 * terminal --medidor SM-0001 --evento TAMPER [--obs "texto"]   reporta (y reenvia lo pendiente)
 * terminal --reenviar                                          solo reenvia lo pendiente
 * </pre>
 */
public final class TerminalCampo {

    private record Pendiente(String id, String medidor, CodigoEvento evento, String observacion) {
        String linea() {
            return id + "\t" + medidor + "\t" + evento.name() + "\t" + observacion.replace('\t', ' ').replace('\n', ' ');
        }
    }

    private TerminalCampo() {
    }

    /** Acepta el nombre de R12 (LAST_GASP) o el de Slice (LastGasp), sin distinguir mayusculas. */
    static CodigoEvento evento(String texto) {
        String buscado = texto.replace("_", "");
        for (CodigoEvento c : CodigoEvento.values()) {
            if (c.name().equalsIgnoreCase(buscado)) {
                return c;
            }
        }
        throw new IllegalArgumentException("Evento desconocido: " + texto
                + " (NORMAL, VOLTAGE_DIP, OVERLOAD, LAST_GASP o TAMPER)");
    }

    public static int ejecutar(Configuracion cfg, Argumentos a) throws Exception {
        Path diario = cfg.ruta("clientes.terminal.diario", "datos/terminal-pendientes.log");
        if (diario.getParent() != null) {
            Files.createDirectories(diario.getParent());
        }
        if (!a.bandera("reenviar")) {
            Pendiente nuevo = new Pendiente(UUID.randomUUID().toString(), a.requerida("medidor"),
                    evento(a.opcion("evento", "TAMPER")), a.opcion("obs", ""));
            Files.writeString(diario, nuevo.linea() + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
            Log.info("Reporte guardado en el diario local (%s)", diario);
        }
        return reenviarPendientes(cfg, a, diario);
    }

    private static int reenviarPendientes(Configuracion cfg, Argumentos a, Path diario) throws IOException {
        List<Pendiente> pendientes = leer(diario);
        if (pendientes.isEmpty()) {
            Log.info("No hay reportes pendientes");
            return 0;
        }
        int maxIntentos = Integer.parseInt(a.opcion("reintentos", "5"));
        long espera = 500;
        for (int intento = 1; intento <= maxIntentos && !pendientes.isEmpty(); intento++) {
            try (ConexionGateway con = new ConexionGateway(cfg, false)) {
                con.iniciarSesion(cfg.texto("clientes.terminal.usuario", "cuadrilla1"),
                        cfg.texto("clientes.terminal.clave", "cuadrilla1"));
                List<Pendiente> restantes = new ArrayList<>(pendientes);
                for (Pendiente p : pendientes) {
                    try {
                        Ack ack = con.gateway.reportarEventoCampo(con.token,
                                new ReporteCampo(p.medidor(), "", p.evento(), p.observacion()));
                        if (ack.resultado == ResultadoAck.Rechazado) {
                            Log.error("Reporte %s rechazado: %s (se descarta)", p.medidor(), ack.detalle);
                        } else {
                            Log.info("Reporte confirmado: %s %s (%s)", p.medidor(), p.evento(), ack.resultado);
                        }
                        restantes.remove(p);
                    } catch (OperacionInvalida e) {
                        Log.error("Reporte %s invalido: %s (se descarta)", p.medidor(), e.motivo);
                        restantes.remove(p);
                    }
                }
                pendientes = restantes;
                escribir(diario, pendientes);
            } catch (LocalException | co.edu.icesi.ami.contrato.AccesoDenegado e) {
                Log.error("Sin conexion con el COD (%s). Intento %d de %d, reintenta en %d ms", e.getClass()
                        .getSimpleName(), intento, maxIntentos, espera);
                try {
                    Thread.sleep(espera);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return 3;
                }
                espera = Math.min(espera * 2, 10_000);
            }
        }
        if (!pendientes.isEmpty()) {
            Log.error("%d reportes siguen pendientes en %s; use --reenviar cuando haya cobertura", pendientes.size(),
                    diario);
            return 3;
        }
        return 0;
    }

    private static List<Pendiente> leer(Path diario) throws IOException {
        List<Pendiente> lista = new ArrayList<>();
        if (!Files.exists(diario)) {
            return lista;
        }
        for (String linea : Files.readAllLines(diario, StandardCharsets.UTF_8)) {
            String[] c = linea.split("\t", -1);
            if (c.length >= 4) {
                lista.add(new Pendiente(c[0], c[1], CodigoEvento.valueOf(c[2]), c[3]));
            }
        }
        return lista;
    }

    private static void escribir(Path diario, List<Pendiente> pendientes) throws IOException {
        StringBuilder sb = new StringBuilder();
        pendientes.forEach(p -> sb.append(p.linea()).append('\n'));
        Files.writeString(diario, sb.toString(), StandardCharsets.UTF_8);
    }
}
