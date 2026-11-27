// Contrato interno de la arquitectura distribuida (Deployment de 5 nodos).
// Solo lo compila el modulo arquitectura-distribuida. El simulador y el monolito usan unicamente AMI.ice.
// Cada interfaz corresponde a una interfaz del diagrama de despliegue (se indica entre parentesis).

#pragma once

#include "AMI.ice"

[["java:package:co.edu.icesi.ami"]]
module contrato
{
    sequence<string> ListaTexto;
    sequence<long> ListaIds;

    // ------------------------------------------------------------------ topologia (IConfigStore)

    struct CircuitoDto
    {
        string circuitId;
        string nombre;
        string subestacionId;
        string zona;
        double tensionKv;
    };
    sequence<CircuitoDto> ListaCircuitos;

    struct TransformadorDto
    {
        string transformerId;
        string circuitId;
        string macromedidorId;
        double capacidadKva;
        double latitud;
        double longitud;
        string barrio;
    };
    sequence<TransformadorDto> ListaTransformadores;

    struct MedidorDto
    {
        string meterId;
        string transformerId;
        string tipoUsuario;
        int estrato;
        double latitud;
        double longitud;
        bool esMacromedidor;
    };
    sequence<MedidorDto> ListaMedidores;

    struct Topologia
    {
        ListaCircuitos circuitos;
        ListaTransformadores transformadores;
        ListaMedidores medidores;
    };

    // Cuenta de la consola o de un cliente externo. La clave nunca viaja ni se guarda: solo su huella con sal.
    struct CuentaUsuario
    {
        string nombre;
        string huellaClave;
        string rol;
        ListaTexto zonas;
    };
    sequence<CuentaUsuario> ListaCuentas;

    // Nodo 3. RepositorioConfig: topologia y configuracion del COD.
    interface IConfigStore
    {
        Topologia obtenerTopologia();
        // Lista vacia si el usuario no existe.
        ListaCuentas buscarCuenta(string nombre);
    };

    // ------------------------------------------------------------------ estado y alarmas

    enum EstadoOperativo { SinDatos, Normal, Alerta, Critico };

    struct EstadoTransformador
    {
        string transformerId;
        string circuitId;
        string zona;
        long ultimoTsMs;            // 0 si aun no hay lecturas
        double ultimoVoltaje;
        double ultimaPotenciaKw;
        CodigoEvento ultimoEvento;
        long lecturas;
        int alarmasAbiertas;
        EstadoOperativo estado;
    };
    sequence<EstadoTransformador> ListaEstados;

    enum EstadoAlarma { Abierta, Atendida, Normalizada };

    struct AlarmaDto
    {
        long id;
        string meterId;
        string transformerId;
        string circuitId;
        long tsMs;
        CodigoEvento evento;
        EstadoAlarma estado;
        long abiertaEnMs;
        long cerradaEnMs;           // 0 si sigue pendiente
    };
    sequence<AlarmaDto> ListaAlarmas;

    // ------------------------------------------------------------------ balance (ILossAnalytics)

    // nivel = "TRANSFORMADOR" o "CIRCUITO". En un circuito, idTransformador va vacio.
    struct FilaBalance
    {
        string nivel;
        int anio;
        int mes;
        string idTransformador;
        string circuitId;
        double inyectadaKwh;
        double registradaKwh;
        double perdidasKwh;
        double porcentaje;
        int alarmasTamper;
        int transformadores;
        int transformadoresCriticos;
        bool critico;
    };
    sequence<FilaBalance> ListaFilasBalance;

    struct ResumenCorrida
    {
        long idCorrida;
        string implementacion;
        string estado;              // EN_CURSO, TERMINADA, FALLIDA, SIN_CORRIDAS
        string estrategia;
        double umbralPct;
        int anio;
        long filasLeidas;
        long duracionMs;
        int paralelismo;
        int criticosTransformador;
        int criticosCircuito;
        string detalle;
    };

    // Nodo 3. RepositorioAMI: series de tiempo, alarmas, estado y resultados del balance.
    interface ITimeSeriesStore
    {
        // Idempotente por (meter_id, ts): devuelve Aceptado o Duplicado por cada lectura.
        LoteAcks guardarLecturas(LoteDatagramas lote);
        // Idempotente por (meter_id, ts, codigo_evento): true si la alarma es nueva.
        bool abrirAlarma(Datagrama d, string circuitId);
        void guardarEstados(ListaEstados estados);
        ListaEstados cargarEstados();
        ListaAlarmas alarmasPendientes(ListaTexto circuitos, int limite);
        // Devuelve una alarma con id 0 si no existe.
        AlarmaDto buscarAlarma(long id);
        // Cambio con compare-and-set: false si el estado actual ya no era el esperado.
        bool cambiarEstadoAlarma(long id, EstadoAlarma esperado, EstadoAlarma nuevo);

        // Resultados del balance (los escribe el MotorPerdidas del nodo 4).
        long crearCorrida(string implementacion, string estrategia, double umbralPct, int anio);
        void guardarBalance(long idCorrida, ListaFilasBalance filas);
        void finalizarCorrida(long idCorrida, long filasLeidas, long duracionMs);
        ResumenCorrida ultimaCorrida();
        ListaFilasBalance consultarBalance(int anio, int mes);
    };

    // ------------------------------------------------------------------ nodo 2: mensajeria y procesamiento

    struct Mensaje
    {
        long id;
        string cola;
        int intentos;
        long encoladoMs;            // instante en que el productor recibio el ACK de la cola
        Datagrama datagrama;
    };
    sequence<Mensaje> ListaMensajes;

    struct EstadisticaCola
    {
        string cola;
        long encolados;
        long pendientes;
        long enProceso;
        long confirmados;
        long reintentados;
        long muertos;
    };
    sequence<EstadisticaCola> ListaEstadisticas;

    // Nodo 2. MessageQueue ofrece IMessageConsumer a los IngestWorker (consumidores competitivos).
    // El productor entra por IRecepcionDatagramas (contrato R12, IMessageProducer del diagrama).
    interface IMessageConsumer
    {
        // Entrega hasta max mensajes y los deja en proceso hasta confirmar, rechazar o vencer el plazo.
        ListaMensajes tomar(string cola, int max, int esperaMs);
        void confirmar(string cola, ListaIds ids);
        // Reintenta el mensaje; tras max_reintentos pasa a la cola de mensajes muertos.
        void rechazar(string cola, ListaIds ids, string motivo);
        ListaEstadisticas estadisticas();
    };

    // Nodo 2. ProcesadorEventos (publicador del Observer y modelo del MVC).
    interface IEventProcessor
    {
        // nuevos: lecturas guardadas por primera vez. reentregados: lecturas que ya estaban guardadas
        // pero cuyo mensaje se reentrego; solo se asegura la alarma de los criticos.
        void procesarLote(LoteDatagramas nuevos, LoteDatagramas reentregados);
        // Devuelve "" si se aplico; si no, el motivo.
        string cambiarEstadoAlarma(long idAlarma, EstadoAlarma nuevo);
        ListaEstados estados();
    };

    // ------------------------------------------------------------------ nodo 5: aplicacion

    exception AccesoDenegado { string motivo; };
    exception OperacionInvalida { string motivo; };

    struct Sesion
    {
        string token;
        string usuario;
        string rol;                 // ADMIN, OPERADOR, CAMPO, EXTERNO
        ListaTexto zonas;           // zonas que vigila (OPERADOR); vacio para los demas
        long expiraMs;
    };

    // Nodo 5. GestorAutenticacion.
    interface ISessionAuth
    {
        string iniciarSesion(string usuario, string clave) throws AccesoDenegado;
        Sesion validar(string token) throws AccesoDenegado;
        void cerrarSesion(string token);
    };

    // Observer: lo implementan NotificadorEstados (suscrito a IceStorm) y cada DashboardCOD (callback).
    interface IStateObserver
    {
        void estadoCambiado(EstadoTransformador estado);
        void alarmaCambiada(AlarmaDto alarma);
    };

    // Nodo 5. NotificadorEstados: registro de suscripciones por zona.
    interface IStateFeed
    {
        void suscribir(string token, ListaTexto zonas, IStateObserver* observador) throws AccesoDenegado;
        void cancelar(string token, IStateObserver* observador);
    };

    struct ReporteCampo
    {
        string meterId;
        string transformerId;
        CodigoEvento evento;
        string observacion;
    };

    // Servicios de consulta y operacion del COD. Los ofrece ControladorWeb (sujeto real del Proxy)
    // y, con la misma interfaz, APIGateway (el proxy). Todas las operaciones llevan el token de sesion.
    interface IWebController
    {
        ListaTexto zonas(string token) throws AccesoDenegado;
        ListaEstados consultarEstado(string token, string zona) throws AccesoDenegado;
        ListaAlarmas consultarAlarmas(string token, string zona) throws AccesoDenegado;
        void cambiarEstadoAlarma(string token, long idAlarma, EstadoAlarma nuevo)
            throws AccesoDenegado, OperacionInvalida;
        // mes = 0 devuelve todos los meses del anio.
        ListaFilasBalance consultarIndicadores(string token, int anio, int mes)
            throws AccesoDenegado, OperacionInvalida;
        long ejecutarBalance(string token, int anio) throws AccesoDenegado, OperacionInvalida;
        ResumenCorrida estadoBalance(string token) throws AccesoDenegado;
        Ack reportarEventoCampo(string token, ReporteCampo reporte) throws AccesoDenegado, OperacionInvalida;
    };

    // Nodo 5. API Gateway (Proxy): misma interfaz que el sujeto real, mas el inicio de sesion.
    interface IAPIGateway extends IWebController
    {
        string iniciarSesion(string usuario, string clave) throws AccesoDenegado;
        void cerrarSesion(string token);
    };

    // Nodo 5. Flujo de estado hacia los dashboards (por el mismo canal SSL del gateway).
    interface IStateStream extends IStateFeed
    {
    };

    // Nodo 4. MotorPerdidas (Fork/Join).
    exception BalanceEnCurso { long idEjecucion; };

    interface ILossAnalytics
    {
        // Asincrono: devuelve el id de la corrida y sigue calculando.
        long iniciarBalance(int anio) throws BalanceEnCurso;
        ResumenCorrida estadoBalance();
        ListaFilasBalance consultarBalance(int anio, int mes);
    };
};
