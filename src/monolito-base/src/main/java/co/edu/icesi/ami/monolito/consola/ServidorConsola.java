package co.edu.icesi.ami.monolito.consola;

import co.edu.icesi.ami.monolito.config.Configuracion;
import co.edu.icesi.ami.monolito.dominio.Alarma;
import co.edu.icesi.ami.monolito.dominio.BalanceCircuito;
import co.edu.icesi.ami.monolito.dominio.BalanceMensual;
import co.edu.icesi.ami.monolito.dominio.Circuito;
import co.edu.icesi.ami.monolito.dominio.EstadoAlarma;
import co.edu.icesi.ami.monolito.dominio.EstadoTransformador;
import co.edu.icesi.ami.monolito.estado.EstadoRed;
import co.edu.icesi.ami.monolito.estado.GestorAlarmas;
import co.edu.icesi.ami.monolito.metricas.RegistroMetricas;
import co.edu.icesi.ami.monolito.persistencia.BaseDatos;
import co.edu.icesi.ami.monolito.persistencia.RepositorioAlarmas;
import co.edu.icesi.ami.monolito.persistencia.RepositorioBalance;
import co.edu.icesi.ami.monolito.topologia.CatalogoTopologia;
import co.edu.icesi.ami.monolito.util.Json;
import co.edu.icesi.ami.monolito.util.Log;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Consola del monolito. La pagina consulta el estado cada consola.polling_ms (polling);
 * no hay notificaciones push. Es el contraste deliberado con el Observer de la arquitectura distribuida.
 */
public final class ServidorConsola implements AutoCloseable {

    private static final Pattern RUTA_ALARMA = Pattern.compile("^/api/alarmas/(\\d+)/(atender|normalizar)$");

    private final Configuracion cfg;
    private final BaseDatos bd;
    private final CatalogoTopologia catalogo;
    private final EstadoRed estadoRed;
    private final GestorAlarmas gestorAlarmas;
    private final RegistroMetricas metricas;
    private final RepositorioAlarmas repoAlarmas = new RepositorioAlarmas();
    private final RepositorioBalance repoBalance = new RepositorioBalance();
    private final HttpServer servidor;
    private final ExecutorService hilos;

    public ServidorConsola(Configuracion cfg, BaseDatos bd, CatalogoTopologia catalogo, EstadoRed estadoRed,
            GestorAlarmas gestorAlarmas, RegistroMetricas metricas) throws IOException {
        this.cfg = cfg;
        this.bd = bd;
        this.catalogo = catalogo;
        this.estadoRed = estadoRed;
        this.gestorAlarmas = gestorAlarmas;
        this.metricas = metricas;
        this.servidor = HttpServer.create(new InetSocketAddress(cfg.consola().host(), cfg.consola().puerto()), 64);
        this.hilos = Executors.newFixedThreadPool(cfg.consola().hilos(), r -> {
            Thread t = new Thread(r, "consola");
            t.setDaemon(true);
            return t;
        });
        servidor.setExecutor(hilos);
        servidor.createContext("/api/", this::atenderApi);
        servidor.createContext("/", this::atenderEstatico);
    }

    public void iniciar() {
        servidor.start();
        Log.info("Consola en http://%s:%d (polling cada %d ms)", cfg.consola().host(), cfg.consola().puerto(),
                cfg.consola().pollingMs());
    }

    private void atenderApi(HttpExchange ex) throws IOException {
        try {
            String ruta = ex.getRequestURI().getPath();
            String metodo = ex.getRequestMethod();
            Map<String, String> q = parametros(ex.getRequestURI().getRawQuery());
            Matcher m = RUTA_ALARMA.matcher(ruta);
            if (m.matches() && metodo.equals("POST")) {
                EstadoAlarma nuevo = m.group(2).equals("atender") ? EstadoAlarma.ATENDIDA : EstadoAlarma.NORMALIZADA;
                Optional<String> error = gestorAlarmas.cambiarEstado(Long.parseLong(m.group(1)), nuevo);
                if (error.isPresent()) {
                    responder(ex, 409, Json.objeto("error", error.get()).json());
                } else {
                    responder(ex, 200, Json.objeto("ok", true).json());
                }
                return;
            }
            if (!metodo.equals("GET")) {
                responder(ex, 405, Json.objeto("error", "metodo no permitido").json());
                return;
            }
            String cuerpo = switch (ruta) {
                case "/api/config" -> Json.objeto("pollingMs", cfg.consola().pollingMs(),
                        "implementacion", cfg.implementacion()).json();
                case "/api/zonas" -> zonas();
                case "/api/estado" -> estado(q.get("zona"));
                case "/api/alarmas" -> alarmas(q.get("zona"));
                case "/api/balance" -> balance();
                case "/api/metricas" -> Json.valor(metricas.fotografia());
                default -> null;
            };
            if (cuerpo == null) {
                responder(ex, 404, Json.objeto("error", "ruta desconocida: " + ruta).json());
            } else {
                responder(ex, 200, cuerpo);
            }
        } catch (Exception e) {
            Log.error("Consola: %s", e);
            responder(ex, 500, Json.objeto("error", String.valueOf(e.getMessage())).json());
        }
    }

    private String zonas() {
        List<Object> lista = new ArrayList<>();
        for (String z : catalogo.zonas()) {
            List<Object> cs = new ArrayList<>();
            for (Circuito c : catalogo.circuitosDeZona(z)) {
                cs.add(Json.objeto("circuitId", c.circuitId(), "nombre", c.nombre()));
            }
            lista.add(Json.objeto("zona", z, "circuitos", cs));
        }
        return Json.arreglo(lista).json();
    }

    private String estado(String zona) {
        String z = zona == null || zona.isBlank() ? catalogo.zonas().get(0) : zona;
        List<Object> ts = new ArrayList<>();
        Map<String, Integer> conteo = new HashMap<>();
        for (EstadoTransformador e : estadoRed.deZona(z)) {
            conteo.merge(e.estado().name(), 1, Integer::sum);
            ts.add(Json.objeto(
                    "transformerId", e.transformerId(),
                    "circuitId", e.circuitId(),
                    "estado", e.estado().name(),
                    "ultimoTimestamp", e.ultimoTimestamp(),
                    "ultimoVoltaje", e.ultimoVoltaje(),
                    "ultimaPotenciaKw", e.ultimaPotenciaKw(),
                    "ultimoEvento", e.ultimoEvento() == null ? null : e.ultimoEvento().name(),
                    "lecturas", e.lecturas(),
                    "alarmasAbiertas", e.alarmasAbiertas()));
        }
        return Json.objeto("zona", z, "generado", Instant.now(), "resumen", conteo, "transformadores", ts).json();
    }

    private String alarmas(String zona) throws Exception {
        List<String> circuitos = new ArrayList<>();
        for (Circuito c : zona == null || zona.isBlank() ? List.copyOf(catalogo.circuitos())
                : catalogo.circuitosDeZona(zona)) {
            circuitos.add(c.circuitId());
        }
        List<Object> lista = new ArrayList<>();
        try (Connection c = bd.nuevaConexion()) {
            for (Alarma a : repoAlarmas.pendientes(c, circuitos, 200)) {
                lista.add(Json.objeto("id", a.id(), "meterId", a.meterId(), "transformerId", a.transformerId(),
                        "circuitId", a.circuitId(), "timestamp", a.timestamp(), "evento", a.evento().name(),
                        "estado", a.estado().name(), "abiertaEn", a.abiertaEn()));
            }
        }
        return Json.arreglo(lista).json();
    }

    private String balance() throws Exception {
        try (Connection c = bd.nuevaConexion()) {
            OptionalLong id = repoBalance.ultimaCorrida(c);
            if (id.isEmpty()) {
                return Json.objeto("idCorrida", null, "transformadores", List.of(), "circuitos", List.of()).json();
            }
            List<Object> ts = new ArrayList<>();
            for (BalanceMensual b : repoBalance.balances(c, id.getAsLong())) {
                ts.add(Json.objeto("anio", b.anio(), "mes", b.mes(), "transformerId", b.transformerId(),
                        "circuitId", b.circuitId(), "inyectadaKwh", b.energiaInyectadaKwh(),
                        "registradaKwh", b.energiaRegistradaKwh(), "porcentaje", b.porcentajePerdidas(),
                        "alarmasTamper", b.alarmasTamper(), "clasificacion", b.clasificacion().name()));
            }
            List<Object> cs = new ArrayList<>();
            for (BalanceCircuito b : repoBalance.circuitos(c, id.getAsLong())) {
                cs.add(Json.objeto("anio", b.anio(), "mes", b.mes(), "circuitId", b.circuitId(),
                        "inyectadaKwh", b.energiaInyectadaKwh(), "registradaKwh", b.energiaRegistradaKwh(),
                        "porcentaje", b.porcentajePerdidas(), "transformadores", b.transformadores(),
                        "transformadoresCriticos", b.transformadoresCriticos(),
                        "clasificacion", b.clasificacion().name()));
            }
            return Json.objeto("idCorrida", id.getAsLong(), "transformadores", ts, "circuitos", cs).json();
        }
    }

    private void atenderEstatico(HttpExchange ex) throws IOException {
        String ruta = ex.getRequestURI().getPath();
        if (ruta.equals("/")) {
            ruta = "/index.html";
        }
        if (ruta.contains("..")) {
            responder(ex, 400, "ruta invalida", "text/plain; charset=utf-8");
            return;
        }
        try (InputStream in = ServidorConsola.class.getResourceAsStream("/consola" + ruta)) {
            if (in == null) {
                responder(ex, 404, "no encontrado", "text/plain; charset=utf-8");
                return;
            }
            byte[] datos = in.readAllBytes();
            ex.getResponseHeaders().set("Content-Type", tipo(ruta));
            ex.sendResponseHeaders(200, datos.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(datos);
            }
        }
    }

    private static String tipo(String ruta) {
        if (ruta.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (ruta.endsWith(".js")) {
            return "text/javascript; charset=utf-8";
        }
        if (ruta.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        return "application/octet-stream";
    }

    private static void responder(HttpExchange ex, int codigo, String json) throws IOException {
        responder(ex, codigo, json, "application/json; charset=utf-8");
    }

    private static void responder(HttpExchange ex, int codigo, String cuerpo, String tipo) throws IOException {
        byte[] datos = cuerpo.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", tipo);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(codigo, datos.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(datos);
        }
    }

    private static Map<String, String> parametros(String query) {
        Map<String, String> m = new HashMap<>();
        if (query == null) {
            return m;
        }
        for (String par : query.split("&")) {
            int i = par.indexOf('=');
            if (i > 0) {
                m.put(URLDecoder.decode(par.substring(0, i), StandardCharsets.UTF_8),
                        URLDecoder.decode(par.substring(i + 1), StandardCharsets.UTF_8));
            }
        }
        return m;
    }

    @Override
    public void close() {
        servidor.stop(0);
        hilos.shutdownNow();
    }
}
