# Proyecto Final Smart Grid AMI: cambios al Deployment y patrones

> **AVISO (2026-11-20): documento obsoleto respecto al diagrama vigente.** Describe una versión anterior del Deployment (Fork/Join en el nodo de analítica, `BusEventosAMI` propio, puertos 9000, 10000 y 10001). La fuente de verdad es `docs/diagramas/deployment/Deployment proyecto.pdf` (modelo `docs/diagramas/deployment/DeploymentProyecto.vpp`): 5 nodos con IceStorm bajo IceBox, `MessageQueue`, `MotorPerdidas` y `APIGateway`, y puertos SSL 10443 y TCP 10100, 10200 y 10300. Ver `docs/CAMBIOS_AL_DEPLOYMENT.md` para lo implementado y lo que falta en el diagrama.


**Para:** el equipo (Danna, Miguel, Daniel, Jose David)
**Qué es:** explicación de todo lo que cambiamos en el Diagrama de Despliegue para el Proyecto Final: qué quitamos, qué agregamos, para qué sirve cada nodo y cada componente, y **dónde se ve cada patrón en el diagrama**.

**Archivos en el repo** (`miguelperezdev/proyecto-final-smartgrid-ami`):
- Diagrama final: `docs/diagramas/deployment/Deployment_5_nodos_patrones.png` (y `.pdf`)
- Modelo de Visual Paradigm: `model/SmartGrid AMI Architecture.vpp`

---

## Índice

1. [Punto de partida: lo que pide el enunciado](#1-punto-de-partida-lo-que-pide-el-enunciado)
2. [Lo que teníamos y lo que nos dijo el profesor](#2-lo-que-teníamos-y-lo-que-nos-dijo-el-profesor)
3. [Qué eliminamos y por qué](#3-qué-eliminamos-y-por-qué)
4. [Los «executionEnvironment»](#4-los-executionenvironment)
5. [Los 5 nodos de procesamiento: para qué sirve cada uno y sus componentes](#5-los-5-nodos-de-procesamiento)
6. [Los dispositivos que están fuera del COD](#6-los-dispositivos-que-están-fuera-del-cod)
7. [Rutas de comunicación](#7-rutas-de-comunicación)
8. [Cómo marcamos los patrones en el diagrama](#8-cómo-marcamos-los-patrones-en-el-diagrama)
9. [Cada patrón: qué resuelve y dónde se ve](#9-cada-patrón-qué-resuelve-y-dónde-se-ve)
10. [Tabla de estereotipos: qué significa cada uno](#10-tabla-de-estereotipos)
11. [Taxonomía de Flynn](#11-taxonomía-de-flynn)
12. [Recorrido de un Last Gasp por el diagrama](#12-recorrido-de-un-last-gasp-por-el-diagrama)
13. [Pendientes y decisiones del equipo](#13-pendientes-y-decisiones-del-equipo)

---

## 1. Punto de partida: lo que pide el enunciado

El enunciado del Proyecto Final (*Arquitectura distribuida, patrones y simulación para Smart Grid AMI*) pide, sobre el Deployment:

| Dónde lo pide | Qué pide | Cómo lo cumplimos |
|---|---|---|
| **Fase 1**, punto 1 | Aplicar la retroalimentación del Parcial 2 **solo** al CUC y al Deployment, y documentar qué se corrigió. | Rehicimos el Deployment (este documento) y el CUC. |
| **Fase 2** | Integrar los patrones vistos en clase (**Observer, MVC, Proxy, Broker, Asynchronous Queuing, Reliable Messaging**, entre otros) y mapear los componentes de Dorfman a los participantes de cada patrón. | Cada patrón tiene sus componentes de Dorfman marcados con un estereotipo (secciones 8 y 9). |
| **Fase 3**, punto 1 | Deployment UML 2.5 multinodo con **Flynn**: nodos de borde/simuladores (**SISD**), clústeres de ingesta/colas y procesamiento analítico paralelo (**MIMD/SIMD**), almacenamiento particionado para series de tiempo y datos relacionales, **«artifact»** y **protocolos de red**. | Cada nodo tiene su estereotipo de Flynn, sus artefactos, su entorno de ejecución y rutas con protocolo y puerto (secciones 4 a 7 y 11). |
| **Fase 4** | Un **simulador concurrente** de medidores, macromedidores y terminales que genere datagramas R12 y eventos críticos, y un **servicio analítico R7** (balance mensual y pérdidas sobre un año de datos). | Agregamos el nodo **Equipo simulador AMI** y el nodo **Analítica anual** con Fork/Join. |
| **Rúbrica**, criterio 3 (25 %) | *"Los patrones aplicados y las decisiones son **reconocibles en los diagramas**."* | Por eso cada patrón se ve en el diagrama con estereotipos y notas, y no solo en el texto del informe. |

---

## 2. Lo que teníamos y lo que nos dijo el profesor

**Deployment del Parcial 2:** unos 12 nodos con productos comerciales (Kafka, Flink, Spark, Cassandra, MinIO, Keycloak, Kong, EMQX, Kubernetes). Los componentes estaban dentro de "subsistemas" y los subsistemas dentro de los nodos.

**Retroalimentación del Parcial 2:**
1. No poner componentes dentro de componentes.
2. No usar tecnologías que no vimos en clase (Kafka, etc.); usar los patrones del curso.
3. Alinear el CUC con el Deployment.

**Retroalimentación de la sustentación:**
> *Corregir el CUC y el Deployment para que planteen una arquitectura funcional, sencilla pero suficiente, a la que luego se le incluyan los patrones de diseño para resolver las tensiones de calidad. **No es necesario tener más de 5 nodos de procesamiento.***

Eso nos dio tres objetivos:
1. **Simplificar:** de ~9 nodos de procesamiento a **5**.
2. **Funcional primero:** que todos los componentes estén conectados por interfaces, sin piezas sueltas.
3. **Patrones encima y visibles** en el diagrama.

> **Criterio de conteo:** los 5 nodos son los que **procesan para el COD**. Los medidores, el colector, la terminal, el simulador, la estación del operador y los clientes externos están en el diagrama, porque sin ellos no se entiende el sistema, pero no los contamos. *(Falta confirmarlo con el profesor.)*

---

## 3. Qué eliminamos y por qué

### 3.1 Nodos que desaparecieron (se fusionaron)

| Nodo viejo | A dónde fue | Por qué |
|---|---|---|
| Nodo broker (Kafka) | **Ingesta y mensajería** | El receptor solo confirma (ACK) cuando el broker guardó el mensaje. Juntos en un nodo ahorran un salto de red en el camino crítico. |
| Nodo de flujo en tiempo real (Flink) | **Servidor de procesamiento y supervisión COD** | Clasificar eventos y calcular el estado son servicios Java del COD, como el resto. |
| Clúster de aplicaciones (Kubernetes) | **Servidor de procesamiento y supervisión COD** | Mismo motivo. En vez de un clúster, hay **2 réplicas** del servidor. |
| Nodo de identidad (Keycloak) | **Servidor de procesamiento y supervisión COD** | La autenticación y los roles son dos componentes Java más (`GestorSesionesAutenticacion`, `GestorUsuariosRoles`). |
| Nodo maestro + nodos trabajadores (Spark) | **Analítica anual** | Con **Fork/Join** el balance se reparte en hilos dentro de una sola máquina. Para el volumen del proyecto no hace falta un clúster. |
| Nodo de series de tiempo (Cassandra) y almacenamiento histórico (MinIO) | **Servidor de base de datos** | PostgreSQL guarda las series y el histórico particionado por mes. Un solo motor es más simple de operar y de explicar. |

### 3.2 Otras cosas eliminadas

| Eliminado | Por qué |
|---|---|
| Nombres de productos (Kafka, Flink, Spark, Cassandra, MinIO, Kubernetes, Keycloak, Kong, EMQX) y formatos (Parquet, CQL, S3, OIDC) | No los vimos en clase y escondían la decisión detrás de una marca: quien leía "Kafka" no veía "Broker con colas durables". |
| Protocolos ajenos al curso (MQTT, CoAP/DTLS, mTLS, OAuth 2.0, OpenAPI) | Mismo motivo. Ahora cada ruta tiene **un** protocolo y puerto. |
| Subsistemas (`SubsistemaIngestaTelemetria`, etc.) | Eran el error de "componentes dentro de componentes". Sus componentes pasaron directo a su nodo. |
| Sensor de subestación | No correspondía a ningún requerimiento que implementemos ni tenía componente. |
| `TrabajadorBalance` e `ITareaBalance` | Con Fork/Join los "trabajadores" son hilos, no componentes ni nodos. |
| Artefactos duplicados o viejos (`decodificador-ami.jar` repetido, `receptor-ami.conf`, «tópicos ami.*», `keyspace ami_series`, `Parquet año/mes/circuito`) | Restos de la versión vieja. |
| Sufijos "2" en nodos, artefactos e interfaces | Copias que crea Visual Paradigm al duplicar elementos. |
| Cantidades tipo "(3..n nodos)" | Las réplicas van en el nombre del nodo y Flynn como estereotipo. |
| Flechas en las rutas | En UML las rutas de comunicación entre nodos no tienen dirección. |
| `IServiciosExternos` y la línea del Gateway hacia `IConsultaSeries` | Rompían el patrón Proxy (ver 9.6). |

---

## 4. Los «executionEnvironment»

**Qué son:** el software sobre el que corre nuestro código dentro del hardware («device»). Por ejemplo, una JVM, un motor de base de datos o un navegador.

**Por qué los pusimos en todos los nodos:**
- En UML 2.5 los **artefactos** (.jar, .apk, .sql) **no van pegados directo al hardware**: van dentro del entorno que los ejecuta.
- Así queda la cadena completa: **«device» → «executionEnvironment» → «artifact» → «manifest» → «component»**. Es lo que pedía el ejemplo de clase y lo que corrige el error de "componentes dentro de componentes".
- **Regla que seguimos:** ningún componente sin entorno. Cuando un entorno tenía un nombre viejo (Kafka, Flink…), **lo renombramos en vez de borrarlo**, para no perder lo que tenía adentro.

**Por qué "ZeroC Ice":** es el middleware que vimos en clase (ejemplo `helloworld`: Gradle, `.ice`, `Server.java`/`Client.java`) y con el que vamos a implementar la Fase 4. El Broker se hace **como patrón** sobre Ice, sin Kafka ni AMQP.

| Nodo | «executionEnvironment» | Por qué ese |
|---|---|---|
| Ingesta y mensajería | `JVM · ZeroC Ice` | Servicios Java que reciben y envían por Ice. |
| Servidor de procesamiento y supervisión COD | `JVM · ZeroC Ice · servidor web` | Recibe eventos por Ice y además sirve la consola por HTTPS/WSS. |
| Analítica anual | `JVM · ZeroC Ice · ForkJoinPool` | Recibe llamadas Ice (`:10001`) y paraleliza el balance con el ForkJoinPool de Java. |
| Servidor de base de datos | `PostgreSQL` | El motor que guarda las series y el histórico. |
| Gateway de APIs en DMZ | `JVM · ZeroC Ice` | El proxy es Java y llama por Ice al servicio real. |
| Nodo de borde | `JVM · ZeroC Ice` | El agente de borde reenvía por Ice. |
| Equipo simulador AMI | `JVM · ZeroC Ice` | El simulador envía por Ice, como un colector más. |
| Terminal de campo | `Android Runtime` | La app de la cuadrilla es un `.apk`. |
| Estación de trabajo del COD | `Navegador web HTML5` | La consola es una aplicación web. |
| Smart Meter y Macromedidor | `Firmware del fabricante` | No es software nuestro, pero el artefacto (firmware) debe ir dentro de un entorno. |

---

## 5. Los 5 nodos de procesamiento

### Nodo 1. Ingesta y mensajería · «MIMD»

**Para qué sirve:** es la **puerta de entrada** de todos los datagramas (medidores, colector, terminal, simulador) y el **broker** que los reparte al resto del sistema.

| Artefacto | Componente | Estereotipo | Para qué sirve |
|---|---|---|---|
| `servicio-ingesta.jar` | **ReceptorDatagramasAMI** | `«reliable receiver»` | Recibe los datagramas por `IRecepcionDatagramas`, los publica en el bus y solo responde ACK cuando el bus ya los guardó. También es **productor** y atiende las conexiones con un **thread pool** (va en su nota). |
| `servicio-ingesta.jar` | **DecodificadorDatagramas** | — | Convierte el datagrama crudo en un registro con los campos de **R12** (`meter_id`, `transformer_id`, `timestamp`, `voltage_rms`, `active_power`, `cumulative_kwh`, `event_code`), lo valida y le agrega el circuito (lo consulta por `IConsultaTopologia`). Toma de la cola y vuelve a publicar en el bus. |
| `colas-ami.json` | **BusEventosAMI** | `«broker»` | El broker. Ofrece `IPublicacionEventos` (para publicar) e `ISuscripcionEventos` (para consumir), con las colas durables `telemetria` y `eventos-criticos` y una cola de mensajes muertos. `colas-ami.json` es la configuración de las colas. |

### Nodo 2. Servidor de procesamiento y supervisión COD (2 réplicas) · «MIMD»

**Para qué sirve:** es el **cerebro operativo del COD**. Consume los eventos del bus, calcula el estado de la red, maneja las alarmas, avisa a las consolas en tiempo real y controla quién entra.

| Artefacto | Componente | Estereotipo | Para qué sirve |
|---|---|---|---|
| `procesador-eventos.jar` | **ClasificadorEventosRed** | `«idempotent consumer»` | Toma los eventos de la cola y los clasifica (Last Gasp, tamper, sobrecarga, caída de tensión) según el catálogo de eventos (`ICatalogoEventos`, R1). Descarta repetidos. |
| `procesador-eventos.jar` | **CalculadorEstadoRed** | `«idempotent consumer»` | Calcula el estado de cada transformador y circuito (`IEstadoRed`), publica los cambios de estado en el bus y guarda la telemetría (`IConsultaSeries`). |
| `supervision-cod.jar` | **GestorCicloAlarmas** | `«idempotent consumer»` | Registra las alarmas y maneja su ciclo (abierta → atendida → normalizada) por `IRegistroAlarmas` e `IGestionAlarmas`. Descarta repetidos para no duplicar alarmas. |
| `supervision-cod.jar` | **PublicadorTiempoReal** | `«subject»` | Avisa (*push*) a las consolas cada cambio de estado o alarma, solo a las que vigilan esa zona (`ICanalTiempoReal`). |
| `supervision-cod.jar` | **GestorZonasOperador** | `«subscription registry»` | Guarda **qué operador vigila qué zona** (R8). El publicador le pregunta por `IAsignacionZonas` a quién avisar. |
| `supervision-cod.jar` | **ServicioMapaGeorreferenciado** | `«controller»` | Atiende lo que hace el operador en el mapa (zoom, filtro, selección) y le entrega los datos a la consola (`IMapaRed`, R4). |
| `topologia-cod.jar` | **GestorTopologiaRed** | `«model»` | La topología de la red: subestación → circuito → transformador → medidor (`IConsultaTopologia`, `IRegistroTopologia`). |
| `seguridad-cod.jar` | **GestorSesionesAutenticacion** | — | Inicio y cierre de sesión, y validación de la sesión (`IAutenticacion`, `IValidacionSesion`, R10). |
| `seguridad-cod.jar` | **GestorUsuariosRoles** | — | Usuarios, roles y permisos (`IAutorizacion`, `IAdministracionAcceso`, R3). |

> **Por qué 2 réplicas:** es el nodo que más trabaja y del que dependen los 30 operadores. Dos réplicas dan disponibilidad sin agregar un nodo distinto.

### Nodo 3. Analítica anual · «SIMD»

**Para qué sirve:** calcula el **balance energético mensual y el % de pérdidas no técnicas (R7)** sobre el año de datos, y marca los transformadores y circuitos críticos. Está **aparte del tiempo real** para que el cálculo pesado no le quite recursos a la supervisión.

| Artefacto | Componente | Estereotipo | Para qué sirve |
|---|---|---|---|
| `analitica-balance.jar` | **CalculadorBalanceEnergetico** | `«fork/join»` | Hace el cálculo: *pérdida = energía del macromedidor − suma de sus medidores*, en paralelo. Lee el histórico (`IHistoricoLecturas`) y la topología (`IConsultaTopologia`) y ofrece `IEjecucionBalance`. |
| `analitica-balance.jar` | **ServicioAnaliticaPerdidas** | `«real subject»` | Lanza el balance, clasifica los críticos y ofrece los indicadores de pérdidas (`IConsultaIndicadores`). Es el **servicio real** detrás del proxy. |
| `analitica-balance.jar` | **ImportadorDatosPiloto** | — | Carga el dataset de un año que entregan los profesores (topología CSV y lecturas) en el histórico (`IImportacionPiloto`). |

### Nodo 4. Servidor de base de datos · «MIMD»

**Para qué sirve:** guarda **todo lo persistente**. Cumple lo que pide el enunciado de "almacenamiento particionado para series de tiempo y datos relacionales".

| Artefacto | Componente | Para qué sirve |
|---|---|---|
| `esquema-cod.sql` | **RepositorioSeriesTiempo** | Telemetría reciente y datos operativos del COD (`IConsultaSeries`). |
| `esquema-lecturas.sql` | **AlmacenHistoricoParticionado** | El histórico de un año, **particionado por mes** para que el Fork/Join lea cada mes por separado (`IHistoricoLecturas`). |

> Los componentes de la BD **solo proveen** interfaces; no consumen del bus.

### Nodo 5. Gateway de APIs en DMZ · «MIMD»

**Para qué sirve:** es la **única puerta para terceros** (empresas, ciudadanos, reguladores, R14). Está en la DMZ, separado de la red del COD.

| Artefacto | Componente | Estereotipo | Para qué sirve |
|---|---|---|---|
| `api-externa.jar` | **APIServiciosExternos** | `«proxy»` | Ofrece `IConsultaIndicadores` a los clientes externos, valida el token, responde desde caché (60 s) y, si no hay caché, le pregunta al servicio real. |

---

## 6. Los dispositivos que están fuera del COD

No cuentan dentro de los 5 nodos, pero el sistema no funciona sin ellos.

| Nodo | Flynn | Entorno / artefacto | Componente | Estereotipo | Para qué sirve |
|---|---|---|---|---|---|
| **Smart Meter** | — | Firmware del fabricante / firmware del medidor | — | — | Mide el consumo del cliente y envía datagramas. |
| **Macromedidor de transformador** | — | Firmware del fabricante / firmware del macromedidor | — | — | Mide la energía que entrega el transformador. Es la base del balance. |
| **Nodo de borde: colector RF Mesh / gateway** | «SISD» | JVM · ZeroC Ice / `agente-borde.jar` | **AgenteBordeAMI** | `«store-and-forward»` | Junta los datagramas de los medidores cercanos y los reenvía a Ingesta. Si se cae el enlace, los guarda y reintenta. |
| **Terminal de campo** | «SISD» | Android Runtime / `app-terminal-campo.apk` | **GestorReporteCampo** | `«store-and-forward»` | La app con la que el técnico reporta eventos de campo. Si no hay cobertura, guarda el reporte y lo envía después. |
| | | | **InterfazBotoneraTerminal** | — | La interfaz de botones de la terminal (restricción de R2). Le pasa el reporte al gestor (`IReporteCampoLocal`). |
| **Equipo simulador AMI** | «SISD» | JVM · ZeroC Ice / `simulador-ami.jar` | **SimuladorAMI** | `«producer»` | Genera la carga de las pruebas de la Fase 4: miles de datagramas R12 y eventos críticos, con un pool de hilos. Lo **agregamos** porque el enunciado lo exige y es parte de lo que entregamos. |
| **Estación de trabajo del COD** | — | Navegador web HTML5 / `consola-cod (SPA + mapa)` | **ConsolaWebCOD** | `«observer»` | La pantalla del operador: el mapa en tiempo real por zona. Es el **observador** del Observer y la **vista** del MVC. |
| **Clientes externos** | — | `cliente HTTP de terceros` | — | — | Sistemas de terceros. Están fuera de nuestro sistema. |

---

## 7. Rutas de comunicación

Las rutas van **entre nodos**, **sin flecha**, con **un** protocolo y puerto:

| Ruta | Etiqueta | Para qué |
|---|---|---|
| Smart Meter – Nodo de borde | `RF Mesh IEEE 802.15.4g` | Red de malla de los medidores. |
| Smart Meter – Ingesta | `NB-IoT` | Medidores sin colector cerca. |
| Macromedidor – Ingesta | `4G LTE` | Energía entregada por el transformador. |
| Nodo de borde – Ingesta | `Ice · tcp :9000` | Datagramas con ACK (Reliable Messaging). |
| Terminal de campo – Ingesta | `Ice · tcp :9000` | Reportes de campo con ACK. |
| Equipo simulador – Ingesta | `Ice · tcp :9000` | Datagramas simulados (Producer-Consumer). |
| Ingesta – Servidor COD | `Ice · tcp :10000` | Publicar y consumir eventos del broker. |
| Servidor COD – Analítica anual | `Ice · tcp :10001` | Lanzar el balance y consultar indicadores. |
| Gateway – Analítica anual | `Ice · tcp :10001` | El proxy le pregunta al servicio real. |
| Servidor COD – Servidor BD | `JDBC :5432` | Guardar y consultar telemetría y topología. |
| Analítica anual – Servidor BD | `JDBC :5432` | Leer el histórico por mes. |
| Servidor COD – Estación del COD | `HTTPS :443 + WebSocket seguro (WSS)` | Mapa (MVC) y avisos en tiempo real (Observer). |
| Clientes externos – Gateway | `HTTPS :443 · REST/JSON + token` | Consultas de terceros (Proxy). |

---

## 8. Cómo marcamos los patrones en el diagrama

| Qué | Dónde va | Ejemplo |
|---|---|---|
| **Rol** del componente en el patrón | **Estereotipo** en el componente | `«broker»`, `«subject»`, `«proxy»` |
| **Mecanismo** (cómo funciona) | **Nota UML** pegada con línea punteada | "Colas durables + cola de mensajes muertos" |
| **Flynn** | Estereotipo en el **nodo** | `«MIMD»` |
| **Colaboración** entre participantes | **Interfaces** de bola (provee) y enchufe (requiere) | `PublicadorTiempoReal` ○── `ICanalTiempoReal` ──◐ `ConsolaWebCOD` |

**Reglas:**
- **Un estereotipo por componente.** Si un componente cumple dos roles, el segundo va en su nota. Ejemplos: `ConsolaWebCOD` es `«observer»` y su nota dice que también es la vista del MVC; `ReceptorDatagramasAMI` es `«reliable receiver»` y su nota dice que también es productor.
- **Estereotipos en inglés y minúscula**, como aparecen los patrones en el material del curso y como los estereotipos estándar de UML.
- **Nunca** hay una línea directa entre dos componentes: siempre se conectan por una interfaz.

---

## 9. Cada patrón: qué resuelve y dónde se ve

### 9.1 Broker
- **Qué resuelve:** los datagramas llegan sin aviso y en ráfagas. Sin intermediario, el receptor tendría que conocer a cada procesador, y uno lento frenaría la ingesta. *(Driver de escalabilidad; QAW de ráfagas.)*
- **Dónde se ve:** nodo **Ingesta y mensajería** → `BusEventosAMI «broker»`.
  - Bola `IPublicacionEventos`: la requieren los que **publican** (`ReceptorDatagramasAMI`, `DecodificadorDatagramas`, `CalculadorEstadoRed`).
  - Bola `ISuscripcionEventos`: la requieren los que **consumen** (`DecodificadorDatagramas`, `ClasificadorEventosRed`, `CalculadorEstadoRed`, `GestorCicloAlarmas`, `PublicadorTiempoReal`).
- **Por qué dos interfaces y no una (`IBusEventos`):** se ve de un vistazo quién produce y quién consume.

### 9.2 Asynchronous Queuing
- **Qué resuelve:** el receptor no espera a que se procese cada datagrama. Lo que no se alcanza a procesar espera en la cola, no en el medidor.
- **Dónde se ve:** la nota de `BusEventosAMI` (colas `telemetria` y `eventos-criticos`) y el artefacto `colas-ami.json` que lo manifiesta.

### 9.3 Reliable Messaging
- **Qué resuelve:** que un **Last Gasp** o una alarma de **fraude/tamper** **no se pierda** sobre redes inestables. Es el escenario (ii) que exige el enunciado: *"Fiabilidad y Entrega Garantizada de señales críticas"*.
- **Dónde se ve:** en 4 piezas a lo largo de todo el camino:

| Pieza | Componente (nodo) | Estereotipo | Qué hace |
|---|---|---|---|
| Guardar y reenviar | `AgenteBordeAMI` (Nodo de borde), `GestorReporteCampo` (Terminal) | `«store-and-forward»` | Si se cae el enlace, guarda en disco y reintenta con espera creciente hasta recibir el ACK. |
| Confirmación | `ReceptorDatagramasAMI` (Ingesta) | `«reliable receiver»` | Da el ACK **solo** cuando el broker ya guardó el mensaje. Si se cae antes, el campo reintenta. |
| Canal durable | `BusEventosAMI` (Ingesta) | `«broker»` + nota | Colas durables (sobreviven a un reinicio) y cola de mensajes muertos para los que fallan muchas veces. |
| No duplicar | `GestorCicloAlarmas`, `ClasificadorEventosRed`, `CalculadorEstadoRed` (Servidor COD) | `«idempotent consumer»` | Como el campo reintenta, el mismo mensaje puede llegar dos veces. Se descarta el repetido con la clave `meter_id + timestamp` para lecturas y `meter_id + timestamp + event_code` para alarmas. |

- **Trade-off:** garantizamos "**al menos una vez**" y descartamos repetidos, porque "exactamente una vez" sale mucho más caro (más latencia).

### 9.4 Producer-Consumer + Thread pool
- **Qué resuelve:** los productores generan más rápido de lo que se procesa. Con un búfer de por medio, cada uno trabaja a su ritmo.
- **Dónde se ve:**
  - Productores: `SimuladorAMI «producer»` (Equipo simulador) y `ReceptorDatagramasAMI` (su nota).
  - Búfer: las colas de `BusEventosAMI`.
  - Consumidores: `ClasificadorEventosRed` y `CalculadorEstadoRed`. Su estereotipo es `«idempotent consumer»`: un consumidor idempotente **sigue siendo** consumidor, así que el mismo estereotipo cubre los dos patrones.
  - Thread pool: en las notas del simulador (N hilos generando en paralelo), del receptor (pool de Ice para las conexiones) y de los consumidores (pool que toma mensajes de la cola).

### 9.5 Observer
- **Qué resuelve:** el escenario (iii) del enunciado, *"Latencia de notificación en tiempo real hacia los 30 operadores del COD"*. Si 30 consolas preguntaran el estado cada segundo, saturarían el servidor. Además, cada operador solo debe ver **sus** zonas.
- **Dónde se ve:**
  - Sujeto: `PublicadorTiempoReal «subject»` (Servidor COD) → bola `ICanalTiempoReal`.
  - Observador: `ConsolaWebCOD «observer»` (Estación del COD) → enchufe a `ICanalTiempoReal`, por la ruta `HTTPS :443 + WSS`.
  - Registro: `GestorZonasOperador «subscription registry»` → bola `IAsignacionZonas`, que requiere el Publicador.
- **Por qué `«subscription registry»` y no `«subscriber»`:** el *subscriber* (el que se suscribe y recibe avisos) es la **consola**. `GestorZonasOperador` no recibe nada: es la **lista** de quién está suscrito a qué zona.

### 9.6 Proxy
- **Qué resuelve:** el escenario (iv), *"Interoperabilidad / modificabilidad para consultas externas"*. Los terceros consultan sin entrar a la red del COD, y el contrato externo no cambia aunque cambien los servicios internos.
- **Dónde se ve:**
  - Proxy: `APIServiciosExternos «proxy»` (Gateway en DMZ). Ofrece `IConsultaIndicadores` a los clientes externos.
  - Sujeto real: `ServicioAnaliticaPerdidas «real subject»` (Analítica anual). Ofrece **la misma** `IConsultaIndicadores`.
  - El proxy **requiere** la `IConsultaIndicadores` del sujeto real, por `Ice · tcp :10001`.
- **Qué cambiamos para que el patrón fuera correcto:**
  1. `IServiciosExternos` → **`IConsultaIndicadores`**. En el Proxy, el cliente no debe notar si habla con el proxy o con el servicio real: los dos ofrecen la misma interfaz.
  2. **Borramos** la línea del proxy hacia `IConsultaSeries`, porque iba directo a la base de datos y se saltaba al sujeto real.
- **Mecanismo (en la nota):** valida el token (proxy de protección) y responde desde caché por 60 s (proxy de caché).

### 9.7 MVC
- **Qué resuelve:** separar la pantalla de la lógica y de los datos. Se puede cambiar el mapa sin tocar la topología, y al revés.
- **Dónde se ve:**
  - View: `ConsolaWebCOD` (en su nota, porque su estereotipo es `«observer»`).
  - Controller: `ServicioMapaGeorreferenciado «controller»`. Provee `IMapaRed` a la vista.
  - Model: `GestorTopologiaRed «model»`. Provee `IConsultaTopologia` al controlador.
- **Regla:** la vista **nunca** va directo al modelo; siempre pasa por el controlador. La vista se entera de los cambios por el Observer.

### 9.8 Fork/Join
- **Qué resuelve:** el balance anual de R7 sobre un año de lecturas es muy pesado para un solo hilo. El enunciado pide comparar su tiempo en el monolito (secuencial) contra la versión distribuida.
- **Dónde se ve:** nodo **Analítica anual «SIMD»** → `CalculadorBalanceEnergetico «fork/join»`, en el entorno `JVM · ZeroC Ice · ForkJoinPool`.
- **Cómo funciona (en la nota):** divide el año en 12 meses y cada mes en bloques de unos 50 transformadores, calcula en paralelo, y el *join* suma por circuito y marca los críticos.
- **Por qué Fork/Join y no "maestro y trabajadores" en varios nodos:** el volumen cabe en una máquina con varios núcleos. Fork/Join reparte en hilos sin el costo de coordinar por red, y así nos quedamos en 5 nodos.

### Resumen: dónde está cada patrón

| Patrón | Nodo(s) | Busca en el diagrama |
|---|---|---|
| Broker | Ingesta | `«broker»` + `IPublicacionEventos` / `ISuscripcionEventos` |
| Asynchronous Queuing | Ingesta | Nota de `BusEventosAMI` + `colas-ami.json` |
| Reliable Messaging | Borde, Terminal, Ingesta, Servidor COD | `«store-and-forward»`, `«reliable receiver»`, `«idempotent consumer»` |
| Producer-Consumer + Thread pool | Simulador, Ingesta, Servidor COD | `«producer»` + consumidores + notas de pool |
| Observer | Servidor COD → Estación | `«subject»`, `«observer»`, `«subscription registry»` + `ICanalTiempoReal` |
| MVC | Servidor COD + Estación | `«controller»`, `«model»` + nota de la consola |
| Proxy | Gateway → Analítica | `«proxy»`, `«real subject»` + `IConsultaIndicadores` (dos veces) |
| Fork/Join | Analítica anual | `«fork/join»` + entorno `ForkJoinPool` + `«SIMD»` |

---

## 10. Tabla de estereotipos

| Estereotipo | Componente(s) | Patrón | Significado en una línea |
|---|---|---|---|
| `«broker»` | BusEventosAMI | Broker | Intermediario entre los que publican y los que consumen. |
| `«reliable receiver»` | ReceptorDatagramasAMI | Reliable Messaging | Solo confirma lo que ya quedó guardado. |
| `«store-and-forward»` | AgenteBordeAMI, GestorReporteCampo | Reliable Messaging | Guarda y reintenta hasta recibir confirmación. |
| `«idempotent consumer»` | ClasificadorEventosRed, CalculadorEstadoRed, GestorCicloAlarmas | Reliable Messaging + Producer-Consumer | Consume de la cola sin procesar dos veces el mismo mensaje. |
| `«producer»` | SimuladorAMI | Producer-Consumer | Genera mensajes hacia el búfer. |
| `«subject»` | PublicadorTiempoReal | Observer | Avisa a los observadores cuando algo cambia. |
| `«observer»` | ConsolaWebCOD | Observer | Recibe los avisos y actualiza la pantalla. |
| `«subscription registry»` | GestorZonasOperador | Observer | Lista de quién está suscrito a qué zona. |
| `«controller»` | ServicioMapaGeorreferenciado | MVC | Atiende las acciones del usuario. |
| `«model»` | GestorTopologiaRed | MVC | Los datos (la topología). |
| `«proxy»` | APIServiciosExternos | Proxy | Representante que protege y guarda caché. |
| `«real subject»` | ServicioAnaliticaPerdidas | Proxy | El servicio de verdad detrás del proxy. |
| `«fork/join»` | CalculadorBalanceEnergetico | Fork/Join | Divide el trabajo, calcula en paralelo y junta. |

**Componentes sin estereotipo de patrón y por qué:** `DecodificadorDatagramas`, `GestorSesionesAutenticacion`, `GestorUsuariosRoles`, `ImportadorDatosPiloto`, `InterfazBotoneraTerminal`, `RepositorioSeriesTiempo` y `AlmacenHistoricoParticionado`. Hacen trabajo funcional (decodificar, autenticar, importar, guardar) pero no son participantes de ningún patrón. **No pusimos patrones donde no resolvían nada.**

---

## 11. Taxonomía de Flynn

| Clase | Nodos | Por qué |
|---|---|---|
| **SISD** | Nodo de borde, Terminal de campo, Equipo simulador AMI | Nodos de borde y simuladores, como pide el enunciado. Un programa sobre su propio flujo de datos. |
| **MIMD** | Ingesta y mensajería, Servidor COD, Servidor BD, Gateway | Corren a la vez componentes distintos sobre datos distintos. El Servidor COD además tiene 2 réplicas. |
| **SIMD** | Analítica anual | La **misma** operación (el balance) sobre muchos datos (transformadores × meses) a la vez. En Java es paralelismo de datos con ForkJoinPool (SIMD lógico), no instrucciones vectoriales. |
| Sin rótulo | Smart Meter, Macromedidor, Estación del COD, Clientes externos | No procesan para el COD. |

---

## 12. Recorrido de un Last Gasp por el diagrama

Sirve para explicar el diagrama en la sustentación siguiendo un solo mensaje:

1. Se va la luz en una casa. El **Smart Meter** alcanza a enviar un *Last Gasp* por **RF Mesh** al **Nodo de borde**.
2. **AgenteBordeAMI** `«store-and-forward»` lo guarda en disco y lo envía a Ingesta por `Ice · tcp :9000`. Si no recibe el ACK, reintenta.
3. **ReceptorDatagramasAMI** `«reliable receiver»` lo recibe y lo publica en **BusEventosAMI** `«broker»`, que lo guarda en la cola durable `eventos-criticos`. **Solo entonces** responde el ACK.
4. **DecodificadorDatagramas** lo toma, extrae los campos R12, le agrega el circuito y lo vuelve a publicar.
5. En el **Servidor COD** (por `Ice · tcp :10000`), **ClasificadorEventosRed** `«idempotent consumer»` lo clasifica como Last Gasp. Si es un reintento repetido, lo descarta.
6. **GestorCicloAlarmas** `«idempotent consumer»` registra la alarma y **CalculadorEstadoRed** actualiza el estado del transformador.
7. **PublicadorTiempoReal** `«subject»` le pregunta a **GestorZonasOperador** `«subscription registry»` quién vigila esa zona y le avisa **solo** a esas consolas por `HTTPS + WSS`.
8. La **ConsolaWebCOD** `«observer»` del operador pinta el transformador en rojo en el mapa (MVC: `ServicioMapaGeorreferenciado` `«controller»` y `GestorTopologiaRed` `«model»`).
9. La telemetría queda guardada en el **Servidor de base de datos** por `JDBC :5432`. A fin de mes, la **Analítica anual** la usa en el balance con **Fork/Join**, y los terceros pueden consultar los indicadores por el **Gateway** `«proxy»`.

---

## 13. Pendientes y decisiones del equipo

**Decisiones:**
- [ ] **Confirmar con el profesor** que los 5 nodos se cuentan solo en el COD.
- [ ] **Tildes:** el diagrama dice "Ingesta y mensajeria" y "Analitica anual", sin tilde. ¿Se corrige en el diagrama, o el informe se escribe igual?
- [ ] **Equipo simulador AMI:** está como «SISD», pero usa varios hilos en paralelo, lo que se parece más a «MIMD». El enunciado dice "simuladores (SISD)". Definir si se deja así o se cambia.

**Diagrama (de forma):**
- [ ] Varias notas se ven cortadas en el PDF: hay que estirarlas.
- [ ] Revisar que estén las notas de store-and-forward e idempotencia, y que la nota del Controller esté pegada a `ServicioMapaGeorreferenciado`.
- [ ] Clientes externos: agregarles un entorno de ejecución.
- [ ] Reducir los cruces de líneas.

**Informe:**
- [ ] Las secciones **3.2, tablas 38–40 y 3.3** describen otra arquitectura (N1–N5, Switch, IceStorm, `IngestWorker`). Hay un borrador para reemplazarlas con este diagrama, y se subirá como sugerencias en el Google Doc.
- [ ] Fichas de la Fase 2 que contradicen el diagrama: "maestro y trabajadores" y `TrabajadorBalance` (ahora es Fork/Join), `IBusEventos` (ahora son dos interfaces) y el sujeto real del Proxy (ahora está en Analítica anual). También faltan fichas de Producer-Consumer, Thread pool y Fork/Join.
- [ ] Cambiar la Figura 2 por el PNG nuevo.
