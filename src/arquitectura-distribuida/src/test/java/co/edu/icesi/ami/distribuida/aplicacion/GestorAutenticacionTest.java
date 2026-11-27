package co.edu.icesi.ami.distribuida.aplicacion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import co.edu.icesi.ami.contrato.AccesoDenegado;
import co.edu.icesi.ami.contrato.CuentaUsuario;
import co.edu.icesi.ami.contrato.Sesion;
import co.edu.icesi.ami.distribuida.util.Claves;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GestorAutenticacionTest {

    private static final Map<String, CuentaUsuario> CUENTAS = Map.of(
            "ana", new CuentaUsuario("ana", Claves.huella("secreta"), "OPERADOR", new String[] {"Comuna 2"}),
            "root", new CuentaUsuario("root", Claves.huella("x"), "ADMIN", new String[] {"*"}));

    private static GestorAutenticacion gestor(int minutos) {
        return new GestorAutenticacion(nombre -> CUENTAS.containsKey(nombre)
                ? new CuentaUsuario[] {CUENTAS.get(nombre)} : new CuentaUsuario[0], minutos);
    }

    @Test
    void iniciaYValidaLaSesion() throws Exception {
        GestorAutenticacion g = gestor(10);
        String token = g.iniciarSesion("ana", "secreta", null);
        Sesion s = g.validar(token, null);
        assertEquals("ana", s.usuario);
        assertEquals("OPERADOR", s.rol);
    }

    @Test
    void rechazaClaveIncorrectaYUsuarioDesconocidoConElMismoMensaje() {
        GestorAutenticacion g = gestor(10);
        AccesoDenegado a = assertThrows(AccesoDenegado.class, () -> g.iniciarSesion("ana", "mala", null));
        AccesoDenegado b = assertThrows(AccesoDenegado.class, () -> g.iniciarSesion("nadie", "x", null));
        assertEquals(a.motivo, b.motivo);
    }

    @Test
    void cerrarSesionInvalidaElToken() throws Exception {
        GestorAutenticacion g = gestor(10);
        String token = g.iniciarSesion("ana", "secreta", null);
        g.cerrarSesion(token, null);
        assertThrows(AccesoDenegado.class, () -> g.validar(token, null));
        assertThrows(AccesoDenegado.class, () -> g.validar(null, null));
    }

    @Test
    void laSesionVence() throws Exception {
        GestorAutenticacion g = gestor(0);
        String token = g.iniciarSesion("ana", "secreta", null);
        Thread.sleep(5);
        assertThrows(AccesoDenegado.class, () -> g.validar(token, null));
    }

    @Test
    void laZonasPermitidasDependenDelRol() throws Exception {
        GestorAutenticacion g = gestor(10);
        List<String> todas = List.of("Comuna 2", "Comuna 3");
        assertEquals(List.of("Comuna 2"), GestorAutenticacion.zonasPermitidas(g.validar(g.iniciarSesion("ana",
                "secreta", null), null), todas));
        assertEquals(todas, GestorAutenticacion.zonasPermitidas(g.validar(g.iniciarSesion("root", "x", null), null),
                todas));
    }

    @Test
    void elNombreCortoCoincideConElDelDatasetSinConfundirComunas() throws Exception {
        GestorAutenticacion g = gestor(10);
        List<String> delDataset = List.of("Comuna 2 (Granada / Santa Monica)", "Comuna 22 (Ciudad Jardin / Pance)");
        assertEquals(List.of(delDataset.get(0)), GestorAutenticacion.zonasPermitidas(
                g.validar(g.iniciarSesion("ana", "secreta", null), null), delDataset));
    }
}
