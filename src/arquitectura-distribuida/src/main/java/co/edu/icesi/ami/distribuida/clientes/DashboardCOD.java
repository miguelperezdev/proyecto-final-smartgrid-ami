package co.edu.icesi.ami.distribuida.clientes;

import co.edu.icesi.ami.contrato.AlarmaDto;
import co.edu.icesi.ami.contrato.EstadoAlarma;
import co.edu.icesi.ami.contrato.EstadoTransformador;
import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.IStateObserver;
import co.edu.icesi.ami.contrato.IStateObserverPrx;
import co.edu.icesi.ami.contrato.IStateStreamPrx;
import co.edu.icesi.ami.distribuida.config.Argumentos;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.util.Json;
import co.edu.icesi.ami.distribuida.util.Log;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.zeroc.Ice.Current;
import com.zeroc.Ice.Identity;
import com.zeroc.Ice.ObjectAdapter;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;

/**
 * DashboardCOD: vista del MVC para el operador. Inicia sesion por SSL en el API Gateway, se suscribe a las zonas
 * que le corresponden y recibe los cambios por un callback sobre la misma conexion (Observer: no consulta
 * periodicamente). Muestra el estado en una pagina local (127.0.0.1) que se alimenta de la copia que el callback
 * mantiene al dia, sin volver a llamar al servidor.
 */
public final class DashboardCOD {

    private final Map<String, EstadoTransformador> estados = new ConcurrentHashMap<>();
    private final Map<Long, AlarmaDto> alarmas = new ConcurrentHashMap<>();
    private final AtomicLong avisos = new AtomicLong();
    private final AtomicLong ultimoAvisoMs = new AtomicLong();

    private DashboardCOD() {
    }

    private static String texto(EstadoTransformador e) {
        return Json.objeto("transformerId", e.transformerId, "circuitId", e.circuitId, "zona", e.zona,
                "ultimoTimestamp", e.ultimoTsMs == 0 ? null : e.ultimoTsMs, "ultimoVoltaje", e.ultimoVoltaje,
                "ultimaPotenciaKw", e.ultimaPotenciaKw, "ultimoEvento", e.ultimoEvento.name(),
                "lecturas", e.lecturas, "alarmasAbiertas", e.alarmasAbiertas, "estado", e.estado.name()).json();
    }

    private static String texto(AlarmaDto a) {
        return Json.objeto("id", a.id, "meterId", a.meterId, "transformerId", a.transformerId,
                "circuitId", a.circuitId, "timestamp", a.tsMs, "evento", a.evento.name(),
                "estado", a.estado.name()).json();
    }

    public static int ejecutar(Configuracion cfg, Argumentos a) throws Exception {
        DashboardCOD d = new DashboardCOD();
        try (ConexionGateway con = new ConexionGateway(cfg, true)) {
            con.iniciarSesion(a.opcion("usuario", cfg.texto("clientes.dashboard.usuario", "operador1")),
                    a.opcion("clave", cfg.texto("clientes.dashboard.clave", "operador1")));
            String[] zonas = con.gateway.zonas(con.token);
            Log.info("Sesion iniciada. Zonas asignadas: %s", String.join(", ", zonas));

            // Callback bidireccional: el servidor nos avisa por la conexion que nosotros abrimos.
            ObjectAdapter adaptador = con.comunicador.createObjectAdapter("");
            IStateObserver servant = new IStateObserver() {
                @Override
                public void estadoCambiado(EstadoTransformador e, Current c) {
                    d.estados.put(e.transformerId, e);
                    d.avisos.incrementAndGet();
                    d.ultimoAvisoMs.set(System.currentTimeMillis());
                }

                @Override
                public void alarmaCambiada(AlarmaDto al, Current c) {
                    if (al.estado == EstadoAlarma.Normalizada) {
                        d.alarmas.remove(al.id);
                    } else {
                        d.alarmas.put(al.id, al);
                    }
                    d.avisos.incrementAndGet();
                    d.ultimoAvisoMs.set(System.currentTimeMillis());
                }
            };
            Identity id = new Identity(UUID.randomUUID().toString(), "dashboard");
            IStateObserverPrx observador = IStateObserverPrx.uncheckedCast(adaptador.add(servant, id));
            adaptador.activate();
            con.gateway.ice_getConnection().setAdapter(adaptador);

            // Carga inicial y luego solo avisos.
            for (String z : zonas) {
                for (EstadoTransformador e : con.gateway.consultarEstado(con.token, z)) {
                    d.estados.put(e.transformerId, e);
                }
                for (AlarmaDto al : con.gateway.consultarAlarmas(con.token, z)) {
                    d.alarmas.put(al.id, al);
                }
            }
            IStateStreamPrx flujo = IStateStreamPrx.checkedCast(con.proxy("IStateStream"));
            flujo.ice_getConnection().setAdapter(adaptador);
            flujo.suscribir(con.token, new String[0], observador);
            Log.info("Suscrito al flujo de estado: %d transformadores, %d alarmas pendientes", d.estados.size(),
                    d.alarmas.size());

            HttpServer http = d.servidor(cfg, a, con, zonas);
            http.start();
            Log.info("Dashboard en http://%s:%d (Ctrl+C para salir)", http.getAddress().getHostString(),
                    http.getAddress().getPort());
            CountDownLatch fin = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                http.stop(0);
                try {
                    flujo.cancelar(con.token, observador);
                } catch (RuntimeException ignorada) {
                    // sin conexion
                }
                fin.countDown();
            }));
            con.comunicador.waitForShutdown();
        }
        return 0;
    }

    private HttpServer servidor(Configuracion cfg, Argumentos a, ConexionGateway con, String[] zonas)
            throws IOException {
        int puerto = Integer.parseInt(a.opcion("puerto", String.valueOf(cfg.entero("clientes.dashboard.http_puerto", 8081))));
        HttpServer http = HttpServer.create(new InetSocketAddress(
                cfg.texto("clientes.dashboard.http_host", "127.0.0.1"), puerto), 0);
        http.createContext("/", ex -> recurso(ex, "/".equals(ex.getRequestURI().getPath()) ? "index.html"
                : ex.getRequestURI().getPath().substring(1)));
        http.createContext("/api/zonas", ex -> responder(ex, 200, Json.valor(List.of(zonas))));
        http.createContext("/api/estado", seguro(ex -> {
            String zona = parametro(ex, "zona");
            List<String> filas = new ArrayList<>();
            Map<String, Integer> resumen = new TreeMap<>();
            new TreeMap<>(estados).values().stream().filter(e -> e.zona.equals(zona)).forEach(e -> {
                filas.add(texto(e));
                resumen.merge(e.estado.name(), 1, Integer::sum);
            });
            responder(ex, 200, Json.objeto("generado", System.currentTimeMillis(), "avisosRecibidos", avisos.get(),
                    "ultimoAviso", ultimoAvisoMs.get() == 0 ? null : ultimoAvisoMs.get(), "resumen", resumen,
                    "transformadores", new Json.Crudo("[" + String.join(",", filas) + "]")).json());
        }));
        http.createContext("/api/alarmas", seguro(ex -> {
            if ("POST".equals(ex.getRequestMethod())) {
                String[] p = ex.getRequestURI().getPath().split("/");
                try {
                    con.gateway.cambiarEstadoAlarma(con.token, Long.parseLong(p[3]),
                            "atender".equals(p[4]) ? EstadoAlarma.Atendida : EstadoAlarma.Normalizada);
                    responder(ex, 200, "{\"ok\":true}");
                } catch (co.edu.icesi.ami.contrato.AccesoDenegado e) {
                    responder(ex, 403, Json.objeto("error", e.motivo).json());
                } catch (co.edu.icesi.ami.contrato.OperacionInvalida e) {
                    responder(ex, 409, Json.objeto("error", e.motivo).json());
                }
                return;
            }
            String zona = parametro(ex, "zona");
            List<String> filas = new ArrayList<>();
            alarmas.values().stream().sorted((x, y) -> Long.compare(x.id, y.id)).forEach(al -> {
                String z = estados.values().stream().filter(e -> e.transformerId.equals(al.transformerId))
                        .map(e -> e.zona).findFirst().orElse("");
                if (zona == null || zona.equals(z)) {
                    filas.add(texto(al));
                }
            });
            responder(ex, 200, "[" + String.join(",", filas) + "]");
        }));
        http.createContext("/api/balance", seguro(ex -> {
            try {
                FilaBalance[] filas = con.gateway.consultarIndicadores(con.token, 2025, 0);
                List<String> t = new ArrayList<>();
                List<String> c = new ArrayList<>();
                for (FilaBalance f : filas) {
                    String j = Json.objeto("anio", f.anio, "mes", f.mes, "transformerId", f.idTransformador,
                            "circuitId", f.circuitId, "inyectadaKwh", f.inyectadaKwh, "registradaKwh", f.registradaKwh,
                            "porcentaje", f.porcentaje, "alarmasTamper", f.alarmasTamper,
                            "transformadores", f.transformadores, "transformadoresCriticos", f.transformadoresCriticos,
                            "clasificacion", f.critico ? "CRITICO" : "NORMAL").json();
                    ("TRANSFORMADOR".equals(f.nivel) ? t : c).add(j);
                }
                responder(ex, 200, "{\"transformadores\":[" + String.join(",", t) + "],\"circuitos\":["
                        + String.join(",", c) + "]}");
            } catch (co.edu.icesi.ami.contrato.AccesoDenegado | co.edu.icesi.ami.contrato.OperacionInvalida e) {
                responder(ex, 409, Json.objeto("error", e.toString()).json());
            }
        }));
        return http;
    }

    /** Un fallo inesperado se responde y se registra: sin esto la pagina solo ve la conexion cortada. */
    private static HttpHandler seguro(HttpHandler manejador) {
        return ex -> {
            try {
                manejador.handle(ex);
            } catch (IOException | RuntimeException e) {
                Log.error("Dashboard %s %s: %s", ex.getRequestMethod(), ex.getRequestURI(), e);
                responder(ex, 502, Json.objeto("error", e.toString()).json());
            }
        };
    }

    private static String parametro(HttpExchange ex, String nombre) {
        String q = ex.getRequestURI().getQuery();
        if (q == null) {
            return null;
        }
        for (String par : q.split("&")) {
            String[] kv = par.split("=", 2);
            if (kv[0].equals(nombre) && kv.length == 2) {
                return java.net.URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static void responder(HttpExchange ex, int codigo, String json) throws IOException {
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(codigo, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    private static void recurso(HttpExchange ex, String nombre) throws IOException {
        if (nombre.contains("..")) {
            ex.sendResponseHeaders(404, -1);
            ex.close();
            return;
        }
        try (InputStream in = DashboardCOD.class.getResourceAsStream("/dashboard/" + nombre)) {
            if (in == null) {
                ex.sendResponseHeaders(404, -1);
                ex.close();
                return;
            }
            byte[] b = in.readAllBytes();
            String tipo = nombre.endsWith(".css") ? "text/css" : nombre.endsWith(".js") ? "text/javascript"
                    : "text/html";
            ex.getResponseHeaders().add("Content-Type", tipo + "; charset=utf-8");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        }
    }
}
