package co.edu.icesi.ami.distribuida.aplicacion;

import co.edu.icesi.ami.contrato.Ack;
import co.edu.icesi.ami.contrato.AccesoDenegado;
import co.edu.icesi.ami.contrato.AlarmaDto;
import co.edu.icesi.ami.contrato.BalanceEnCurso;
import co.edu.icesi.ami.contrato.CodigoEvento;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.EstadoAlarma;
import co.edu.icesi.ami.contrato.EstadoTransformador;
import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.IEventProcessorPrx;
import co.edu.icesi.ami.contrato.ILossAnalyticsPrx;
import co.edu.icesi.ami.contrato.IRecepcionDatagramasPrx;
import co.edu.icesi.ami.contrato.ITimeSeriesStorePrx;
import co.edu.icesi.ami.contrato.IWebController;
import co.edu.icesi.ami.contrato.OperacionInvalida;
import co.edu.icesi.ami.contrato.ReporteCampo;
import co.edu.icesi.ami.contrato.ResumenCorrida;
import co.edu.icesi.ami.contrato.Sesion;
import co.edu.icesi.ami.distribuida.dominio.Circuito;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import com.zeroc.Ice.Current;
import com.zeroc.Ice.LocalException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Componente ControladorWeb del nodo 5: controlador del MVC y sujeto real del Proxy.
 *
 * Atiende lo que hace el operador (consultar el estado de su zona, gestionar alarmas, pedir indicadores) y lo
 * traduce a llamadas a los otros nodos: estado cacheado por el notificador, alarmas en RepositorioAMI, cambio de
 * alarma en ProcesadorEventos, indicadores en MotorPerdidas y reportes de campo hacia la ingesta.
 * No esta expuesto en ningun puerto: solo lo invoca el APIGateway (el proxy), que valida y limita antes.
 * Aqui solo se recorta lo que cada usuario puede ver segun sus zonas.
 */
public final class ControladorWeb implements IWebController {

    private final CatalogoTopologia catalogo;
    private final GestorAutenticacion auth;
    private final NotificadorEstados notificador;
    private final ITimeSeriesStorePrx almacen;
    private final ILossAnalyticsPrx analitica;
    private final IEventProcessorPrx procesador;
    private final IRecepcionDatagramasPrx ingesta;

    public ControladorWeb(CatalogoTopologia catalogo, GestorAutenticacion auth, NotificadorEstados notificador,
            ITimeSeriesStorePrx almacen, ILossAnalyticsPrx analitica, IEventProcessorPrx procesador,
            IRecepcionDatagramasPrx ingesta) {
        this.catalogo = catalogo;
        this.auth = auth;
        this.notificador = notificador;
        this.almacen = almacen;
        this.analitica = analitica;
        this.procesador = procesador;
        this.ingesta = ingesta;
    }

    private List<String> zonas(Sesion s) {
        return GestorAutenticacion.zonasPermitidas(s, catalogo.zonas());
    }

    private void exigirZona(Sesion s, String zona) throws AccesoDenegado {
        if (!zonas(s).contains(zona)) {
            throw new AccesoDenegado("la zona '" + zona + "' no esta asignada al usuario " + s.usuario);
        }
    }

    /** Un nodo que no responde llega como excepcion de Ice; el cliente recibe un motivo claro. */
    private static <T> T remoto(String servicio, Supplier<T> llamada) throws OperacionInvalida {
        try {
            return llamada.get();
        } catch (LocalException e) {
            throw new OperacionInvalida("el servicio " + servicio + " no esta disponible (" + e.ice_id() + ")");
        }
    }

    @Override
    public String[] zonas(String token, Current current) throws AccesoDenegado {
        return zonas(auth.validar(token, null)).toArray(new String[0]);
    }

    @Override
    public EstadoTransformador[] consultarEstado(String token, String zona, Current current) throws AccesoDenegado {
        exigirZona(auth.validar(token, null), zona);
        return notificador.estadosDeZona(zona).toArray(new EstadoTransformador[0]);
    }

    @Override
    public AlarmaDto[] consultarAlarmas(String token, String zona, Current current) throws AccesoDenegado {
        exigirZona(auth.validar(token, null), zona);
        List<String> circuitos = catalogo.circuitosDeZona(zona).stream().map(Circuito::circuitId).toList();
        try {
            return almacen.alarmasPendientes(circuitos.toArray(new String[0]), 200);
        } catch (LocalException e) {
            return new AlarmaDto[0];
        }
    }

    @Override
    public void cambiarEstadoAlarma(String token, long idAlarma, EstadoAlarma nuevo, Current current)
            throws AccesoDenegado, OperacionInvalida {
        Sesion s = auth.validar(token, null);
        AlarmaDto a = remoto("RepositorioAMI", () -> almacen.buscarAlarma(idAlarma));
        if (a.id == 0) {
            throw new OperacionInvalida("No existe la alarma " + idAlarma);
        }
        exigirZona(s, catalogo.circuito(a.circuitId).map(Circuito::zona).orElse(""));
        String error = remoto("ProcesadorEventos", () -> procesador.cambiarEstadoAlarma(idAlarma, nuevo));
        if (!error.isEmpty()) {
            throw new OperacionInvalida(error);
        }
    }

    @Override
    public FilaBalance[] consultarIndicadores(String token, int anio, int mes, Current current)
            throws AccesoDenegado, OperacionInvalida {
        Sesion s = auth.validar(token, null);
        if (mes < 0 || mes > 12) {
            throw new OperacionInvalida("mes fuera de rango: " + mes);
        }
        FilaBalance[] filas = remoto("MotorPerdidas", () -> analitica.consultarBalance(anio, mes));
        // Un operador con zonas restringidas solo ve los circuitos de sus zonas; ADMIN y EXTERNO ven todo.
        if (!"OPERADOR".equals(s.rol)) {
            return filas;
        }
        Set<String> circuitosPermitidos = new java.util.HashSet<>();
        for (String z : zonas(s)) {
            catalogo.circuitosDeZona(z).forEach(c -> circuitosPermitidos.add(c.circuitId()));
        }
        List<FilaBalance> visibles = new ArrayList<>();
        for (FilaBalance f : filas) {
            if (circuitosPermitidos.contains(f.circuitId)) {
                visibles.add(f);
            }
        }
        return visibles.toArray(new FilaBalance[0]);
    }

    @Override
    public long ejecutarBalance(String token, int anio, Current current) throws AccesoDenegado, OperacionInvalida {
        auth.validar(token, null);
        try {
            return remoto("MotorPerdidas", () -> {
                try {
                    return analitica.iniciarBalance(anio);
                } catch (BalanceEnCurso e) {
                    throw new IllegalStateException("ya hay un balance en curso (corrida " + e.idEjecucion + ")");
                }
            });
        } catch (IllegalStateException e) {
            throw new OperacionInvalida(e.getMessage());
        }
    }

    @Override
    public ResumenCorrida estadoBalance(String token, Current current) throws AccesoDenegado {
        auth.validar(token, null);
        try {
            return analitica.estadoBalance();
        } catch (LocalException e) {
            return new ResumenCorrida(0, "", "NO_DISPONIBLE", "", 0, 0, 0, 0, 0, 0, 0, e.ice_id());
        }
    }

    /**
     * Reporte de la terminal de campo: se convierte en un datagrama R12 y entra por la ingesta como cualquier otro
     * productor, asi recibe el mismo trato fiable (cola durable, idempotencia) que un evento de un medidor.
     */
    @Override
    public Ack reportarEventoCampo(String token, ReporteCampo r, Current current)
            throws AccesoDenegado, OperacionInvalida {
        auth.validar(token, null);
        Optional<Medidor> medidor = catalogo.medidor(r.meterId);
        if (medidor.isEmpty()) {
            throw new OperacionInvalida("medidor desconocido: " + r.meterId);
        }
        String transformador = medidor.get().transformerId();
        if (r.transformerId != null && !r.transformerId.isBlank() && !r.transformerId.equals(transformador)) {
            throw new OperacionInvalida("el medidor " + r.meterId + " pertenece a " + transformador);
        }
        EstadoTransformador e = notificador.estadoDe(transformador);
        double voltaje = e == null ? 0 : e.ultimoVoltaje;
        double potencia = e == null ? 0 : e.ultimaPotenciaKw;
        Datagrama d = new Datagrama(r.meterId, transformador, System.currentTimeMillis(), voltaje, potencia, 0,
                r.evento == null ? CodigoEvento.Tamper : r.evento);
        return remoto("la ingesta", () -> ingesta.enviar(d));
    }
}
