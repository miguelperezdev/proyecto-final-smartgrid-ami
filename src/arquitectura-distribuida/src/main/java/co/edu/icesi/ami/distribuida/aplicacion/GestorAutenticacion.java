package co.edu.icesi.ami.distribuida.aplicacion;

import co.edu.icesi.ami.contrato.AccesoDenegado;
import co.edu.icesi.ami.contrato.CuentaUsuario;
import co.edu.icesi.ami.contrato.ISessionAuth;
import co.edu.icesi.ami.contrato.Sesion;
import co.edu.icesi.ami.distribuida.util.Claves;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Current;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Componente GestorAutenticacion (ISessionAuth): inicio y cierre de sesion, y validacion del token.
 * Las cuentas, roles y zonas los consulta en IConfigStore (RepositorioConfig, nodo 3). Las sesiones viven en memoria
 * y vencen.
 */
public final class GestorAutenticacion implements ISessionAuth {

    /** Consulta de una cuenta por nombre: en el nodo 5 es {@code IConfigStorePrx::buscarCuenta}. */
    public interface Cuentas {
        CuentaUsuario[] buscar(String nombre);
    }

    private final Cuentas cuentas;
    private final Map<String, Sesion> sesiones = new ConcurrentHashMap<>();
    private final long sesionMs;
    private final SecureRandom azar = new SecureRandom();
    /** Se verifica contra esta huella cuando el usuario no existe, para que la respuesta tarde lo mismo. */
    private final String huellaSenuelo = Claves.huella("senuelo");

    public GestorAutenticacion(Cuentas cuentas, int sesionMinutos) {
        this.cuentas = cuentas;
        this.sesionMs = sesionMinutos * 60_000L;
    }

    @Override
    public String iniciarSesion(String usuario, String clave, Current current) throws AccesoDenegado {
        CuentaUsuario[] halladas = usuario == null ? new CuentaUsuario[0] : cuentas.buscar(usuario);
        CuentaUsuario u = halladas.length == 1 ? halladas[0] : null;
        // El mismo mensaje y el mismo costo para usuario desconocido y clave incorrecta.
        boolean ok = Claves.verificar(clave == null ? "" : clave, u == null ? huellaSenuelo : u.huellaClave)
                && u != null;
        if (!ok) {
            pausaAnteFallo();
            Log.error("Inicio de sesion rechazado para '%s'", usuario);
            throw new AccesoDenegado("usuario o clave incorrectos");
        }
        byte[] bytes = new byte[24];
        azar.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sesiones.put(token, new Sesion(token, u.nombre, u.rol, u.zonas, System.currentTimeMillis() + sesionMs));
        Log.info("Sesion iniciada: %s (%s)", u.nombre, u.rol);
        return token;
    }

    @Override
    public Sesion validar(String token, Current current) throws AccesoDenegado {
        Sesion s = token == null ? null : sesiones.get(token);
        if (s == null) {
            throw new AccesoDenegado("sesion invalida");
        }
        if (s.expiraMs < System.currentTimeMillis()) {
            sesiones.remove(token);
            throw new AccesoDenegado("sesion vencida");
        }
        return s;
    }

    @Override
    public void cerrarSesion(String token, Current current) {
        if (token != null && sesiones.remove(token) != null) {
            Log.info("Sesion cerrada");
        }
    }

    /** Frena la fuerza bruta: cada intento fallido tarda lo mismo. */
    private static void pausaAnteFallo() {
        try {
            Thread.sleep(250);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Una zona asignada coincide con la zona del dataset si es igual o es su nombre corto: "Comuna 2" corresponde a
     * "Comuna 2 (Granada / Santa Monica)" pero no a "Comuna 22 (...)".
     */
    static boolean coincide(String asignada, String zona) {
        return zona.equals(asignada) || zona.startsWith(asignada + " (");
    }

    /** Zonas que la sesion puede ver, dadas las zonas existentes. "*" y ADMIN ven todas. */
    public static List<String> zonasPermitidas(Sesion s, List<String> todas) {
        if ("ADMIN".equals(s.rol) || List.of(s.zonas).contains("*")) {
            return new ArrayList<>(todas);
        }
        List<String> permitidas = new ArrayList<>();
        for (String z : todas) {
            if (Arrays.stream(s.zonas).anyMatch(asignada -> coincide(asignada, z))) {
                permitidas.add(z);
            }
        }
        return permitidas;
    }
}
