# Lo implementado que no está en el Deployment, y cómo corregir el diagrama

Base: `docs/diagramas/deployment/Deployment proyecto.pdf` y las relaciones `usage`/`realization` guardadas en `docs/diagramas/deployment/DeploymentProyecto.vpp`, con las que se contrastó el código el 2026-11-27 (esas relaciones son iguales en el `.vpp` del 22 de noviembre y en la copia del 20). El PDF es del 20 de noviembre: si el `.vpp` cambió después en su disposición, hay que volver a exportarlo. Una versión anterior de este documento daba por faltantes relaciones que sí están dibujadas y ubicaba mal `LectorDataSet`; los puntos 3, 4, 9 y 13 quedan corregidos. **Actualización 2026-11-29:** el diagrama y el código pasaron a **6 nodos**. N4 es ahora el **Master** analítico (`MotorPerdidas`) y el nuevo **N6 Worker analítico {1..N}** (`WorkerPerdidas`, `LectorDataSet`) calcula el balance; el Fork/Join dentro de N4 se reemplazó por el patrón Master/Worker, y su código (`CalculadorBalanceForkJoin`, `FuenteSegmentos` y las copias de `AlmacenColumnar`, `SelectorFuente`, `LectorDataSet` e `IDataReader` del paquete `analitica`) se eliminó en el commit `a1e3c3d`, porque nada lo usaba. Los puntos 1, 13, 19, 28 y 29 y la sección 2c reflejan ese cambio. La implementación (`src/arquitectura-distribuida`) sigue el diagrama: 6 nodos, mismos componentes, mismas interfaces, mismos puertos (SSL 10443; TCP 10100, 10200, 10300 y los de cada Worker, 10310 y 10311). Este documento lista únicamente lo que hubo que decidir o agregar porque el diagrama no lo define, y lo que el diagrama dice pero no se hizo igual. Cada punto indica qué cambiar en Visual Paradigm para que el diagrama y el código cuenten lo mismo.

Prioridad: **A** = el diagrama queda incompleto o equivocado sin el cambio (afecta la sustentación); **B** = precisión recomendable; **C** = detalle opcional.

## 1. Componentes y puertos que faltan en el diagrama

| # | Prioridad | Qué se implementó | Dónde está en el diagrama | Corrección |
|---|---|---|---|---|
| 1 | A | **PostgreSQL** como almacén de `RepositorioAMI` y `RepositorioConfig` (bases `ami_series` y `ami_cod`, tablas de histórico particionadas por mes). Solo N3 abre conexiones JDBC: los Workers (N6) leen el histórico por `IDataReader` (Ice, 10200) | N3 solo tiene la JVM con Ice y los repositorios; no aparece la base | Agregar en N3 un `<<executionEnvironment>> PostgreSQL` con `<<artifact>> ami_series` y `ami_cod`. Conectar `RepositorioAMI` y `RepositorioConfig` con una dependencia `JDBC 5432` (solo local al nodo) |
| 2 | A | **Puerto 10101** (gestor de tópicos de IceStorm), **10102** (publicación) y **10199** (administración de IceBox, solo 127.0.0.1) | IceBox/IceStorm aparece sin puertos | Agregar `<<manifest>> ICE TCP 10101,10102` al componente IceStorm y anotar 10199 como administración local |
| 3 | B | **Puerto 10400** del `NotificadorEstados` en N5: es donde IceStorm entrega los avisos | Las relaciones con IceStorm (`IEventChannel`, `IstateObserver`) ya están dibujadas; falta solo el puerto | Agregar `<<manifest>> ICE TCP 10400` en N5 |
| 4 | A | `ControladorWeb` (N5) entrega el reporte de la terminal de campo a la ingesta (N2, puerto 10100) como un datagrama R12 | `ControladorWeb` ya usa `IEventProcessor`, `ITimeSeriesStore`, `ILossAnalytics` e `IconfigStore`; **falta únicamente** su dependencia hacia `IMessageProducer` de `MessageQueue` | Agregar el `usage` `ControladorWeb` → `IMessageProducer` |
| 5 | B | `NotificadorEstados` llama de vuelta al dashboard: el `IStateObserver` del dashboard es un **callback bidireccional por la misma conexión SSL** abierta por el cliente (no abre puerto en el cliente) | El Dashboard tiene enlace al gateway, sin indicar el sentido del aviso | Dibujar `IStateObserver` en el `DashboardCOD` como interfaz proporcionada, y anotar "callback sobre la conexión SSL 10443 iniciada por el cliente" |
| 6 | B | El **dashboard sirve una página local** en `127.0.0.1:8081` (vista del MVC) alimentada por el callback | Solo `MVC vistas DashboardCod.jar` | Agregar `<<manifest>> HTTP 8081 (solo localhost)` o una nota en el artefacto |
| 7 | B | **Diario en disco de las colas** (`datos/cola/*.log`, fsync en grupo) y colas `telemetria`, `eventos-criticos` y `mensajes-muertos` | `MessageQueue` es un componente sin artefactos | Agregar `<<artifact>> colas-ami (diario en disco)` a `MessageQueue` y una nota con las tres colas |
| 8 | B | **Certificados SSL**: CA propia, `servidor.p12` (N5) y `confianza.p12` (N5 y cada cliente) | Los enlaces dicen "ICE SSL 10443" sin artefactos | Agregar `<<artifact>> servidor.p12` en N5 y `confianza.p12` en Dashboard, Terminal y Consumidor externo |
| 9 | B | **Cuentas, roles y zonas.** `GestorAutenticacion` las consulta en `IConfigStore`, como dice el diagrama (operación `buscarCuenta`). `RepositorioConfig` las guarda en la tabla `usuario` de `ami_cod`, solo con la huella PBKDF2 de la clave, y las carga desde el YAML del nodo 3 al arrancar. Roles: `ADMIN`, `OPERADOR`, `CAMPO`, `EXTERNO` | La relación ya está dibujada | Opcional: nota con los roles y, si el modelo lista operaciones, agregar `buscarCuenta` a `IconfigStore`. El tramo interno 10200 va sin cifrar |
| 10 | C | Archivo de configuración `arquitectura.yaml` por nodo (y `icebox.cfg` / `icestorm.cfg`, estos sí están) | Solo `icestorm.cfg` | Agregar `<<artifact>> arquitectura.yaml` a cada nodo |
| 11 | C | `IngestWorker {1..N}`: los workers pueden correr como hilos del nodo 2 o como procesos aparte (comando `trabajador`) | Ya se dibuja `{1..N}` en una JVM | Sin cambio obligatorio; opcional anotar "N hilos o N procesos" |

## 2. Diferencias entre el diagrama y lo construido

| # | Prioridad | Diagrama | Implementación | Qué decidir y corregir |
|---|---|---|---|---|
| 12 | B | `PersistirDatagramasEmisor` (`IPersistEmisor`) en N1: el emisor persiste en disco los datagramas antes de enviarlos | **Implementado para los eventos críticos** (`LAST_GASP`, `TAMPER`), en el simulador que comparten el monolito y la distribuida. Los guarda con `fsync` antes de enviarlos, los marca con el ACK y reenvía lo pendiente al arrancar o con `--reenviar`. Los normales no se persisten | La relación `SimuladorAMI` → `IpersistEmisor` ya coincide. Agregar el `<<artifact>> criticos-<destino>.log` en N1 y la nota "solo eventos críticos" |
| 13 | B | `LectorDataSet` y `LectorDataset.jar` en N6; `IDataReader` ofrecido por N3 | **Coincide** con el diagrama del 29 de noviembre. `IDataReader` es una interfaz Ice de `RepositorioAMI` (N3, puerto 10200) que entrega un mes del histórico por lotes en columnas; `LectorDataSet` (N6) la consume. Ya no hay JDBC fuera de N3 | Anotar el puerto `ICE TCP 10200` en el enlace N6 → N3 |
| 14 | A | Puerto de la ingesta | Monolito en 9000; distribuida en **10100** | Sin cambio en la distribuida (el PDF ya dice 10100). El simulador apunta a un puerto u otro con `--endpoint`. Quitar cualquier mención a 9000/10000/10001 de los documentos viejos (ver sección 4) |
| 15 | B | `IEventChannel` e `IStateObserver` entre N2 y N5 | `IEventChannel` es el **tópico `estados-red` de IceStorm**; el publicador (`ProcesadorEventos`) usa el proxy de publicación y el suscriptor es `NotificadorEstados`. `IStateObserver` lo implementan `NotificadorEstados` y cada dashboard | Rotular la relación N2 → IceStorm → N5 como "tópico estados-red (oneway)" |
| 16 | B | `ISessionAuth`, `IWebController`, `IStateFeed`, `IStateStream`, `IAPIGateway` | `IAPIGateway extends IWebController` (el proxy tiene la misma interfaz que el sujeto real) y añade `iniciarSesion/cerrarSesion`; `IStateStream extends IStateFeed` y se ofrece por el mismo puerto SSL | Mostrar en el diagrama la relación de herencia, o una nota "misma interfaz que el sujeto real (Proxy)" |
| 17 | B | Terminal de campo → gateway | `TerminalCampo` envía `reportarEventoCampo` al gateway; `ControladorWeb` lo convierte en un datagrama R12 y lo entrega a la ingesta, que le da el mismo tratamiento fiable que a un medidor. La terminal guarda y reenvía (diario local) si no hay cobertura | Agregar la nota en `TerminalCampo`: "guardar y reenviar" y la ruta Terminal → Gateway → ControladorWeb → MessageQueue |
| 18 | B | Rótulos del PDF | Los rótulos `<ICE TPC ...>` (TPC por TCP), `<ICE 10100 4G TPC>` (4G) y `<ICE SSL 10443L>` tienen erratas | Corregir a `ICE TCP 10100`, `ICE TCP 10100 (4G)` y `ICE SSL 10443` |
| 19 | C | `Nodo SISD / MIMD / SIMD` | N4 (Master) y N6 (Workers) son `MIMD`: el Master parte el año en 12 tareas (un mes por bloque de 20 transformadores) y cada Worker, un proceso aparte, las calcula con sus propios hilos | Sin cambio; en la sustentación explicar que los Workers pueden correr en la misma PC (dos procesos, puertos 10310 y 10311) o en PC distintas |
| 20 | C | N3 `MIMD` | Una sola JVM con un `ThreadPool` de Ice atiende a la vez `ITimeSeriesStore` e `IConfigStore` | Sin cambio |
| 21 | A | `API Gateway` usa `ITimeSeriesStore` | El gateway **no** accede al almacenamiento: todo pasa por `ControladorWeb`, que es el sujeto real del Proxy | Borrar ese `usage` (`ControladorWeb` → `ITimeSeriesStore` ya existe). Dejarlo permitiría saltarse la autorización del proxy |
| 22 | B | `IngestWorker {1..N}` usa `ITimeSeriesStore` y también `IPersistReceptor` | El worker solo usa `IPersistReceptor`; quien llama a `ITimeSeriesStore` es `PersistirDatagramas` | Mover el origen de ese `usage` de `IngestWorker` a `PersistirDatagramas` |
| 23 | C | `RepositorioConfig` tiene a la vez `realization` y `usage` de `IconfigStore` | Solo la realiza | Borrar el `usage` |
| 24 | C | `ProcesadorEventos` y `ControladorWeb` usan `IconfigStore` | La topología se pide por `IConfigStore` al arrancar el nodo (la clase de arranque la entrega al componente) y queda en memoria | Sin cambio; opcional anotar "al arrancar" |
| 25 | B | `IMessageProducer` | En el contrato Slice se llama `IRecepcionDatagramas`: es el contrato R12 que comparten el monolito y la distribuida | Nota en la interfaz: "`IRecepcionDatagramas` en `AMI.ice`" |
| 26 | B | Un artefacto `.jar` por componente (con `Servidor-Aplicacion.jar` y `ServidorAplicacion.jar` repetidos) | Un solo `arquitectura-distribuida-all.jar`; el nodo se elige con el comando (`almacenamiento`, `ingesta`, `analitica`, `aplicacion`, `dashboard`, `terminal`, `cliente`) | Nota en el diagrama "los artefactos son partes lógicas de un mismo jar", o reemplazarlos por ese artefacto con su comando en cada nodo |
| 27 | C | `{1..N}` en la ingesta | Solo los `IngestWorker` se replican en otros procesos (`trabajador`); la cola y `ProcesadorEventos` son uno | Dejar la multiplicidad únicamente en `IngestWorker` |

## 2b. Cambios por rendimiento (hay que llevarlos al diagrama)

| # | Prioridad | Cambio | Corrección en el diagrama |
|---|---|---|---|
| 28 | A | **`AlmacenColumnar`** en N6: copia columnar local del histórico (un archivo por mes, mapeado en memoria), construida con el comando `columnar` a partir de `IDataReader`. Es la fuente por defecto de cada Worker (`worker.fuente: columnar`); si falta o es de otra carga, el Worker lee de N3 (`remota`) y lo avisa | Agregar en N6 el componente `AlmacenColumnar`, que realiza `IPartitionLoader` igual que `LectorDataSet`, y el `<<artifact>> historico-columnar (mes-MM.col)` |
| 29 | B | **Master/Worker**: 12 tareas (mes × bloque de 20 transformadores), hasta 4 en vuelo por Worker, reasignación si un Worker no entrega en 120 s | Anotar en `MotorPerdidas`: "Master: reparte tareas por `ITaskAssign` y recibe por `IResultCollector`" |
| 30 | B | **`IngestWorker` dedicado a `eventos-criticos`**, además de los `{1..N}` | Nota en `IngestWorker {1..N}`: "+1 dedicado a eventos críticos" |
| 31 | C | Diario de la cola preasignado, con CRC por registro | Sin cambio en el diagrama |

Cifras y justificación: `docs/RENDIMIENTO.md`.

## 2c. Master/Worker (N4 y N6): lo que falta rotular en el diagrama

| # | Prioridad | Qué se implementó | Corrección en el diagrama |
|---|---|---|---|
| 32 | A | Cada Worker publica `ITaskAssign` en su propio puerto: **10310** y **10311** en el despliegue de una PC (`analitica.trabajadores` en el YAML) | Agregar `<<manifest>> ICE TCP 10310..10311` en N6 |
| 33 | A | `IResultCollector` lo ofrece el Master en el **mismo puerto 10300** que `ILossAnalytics` | Rotular el enlace N6 → N4 como `ICE TCP 10300` |
| 34 | B | El Master cuenta como "Workers que trabajaron" solo a los que entregaron un resultado. Antes del 2026-11-29 contaba cada Worker dos veces (por el nombre del proxy y por el que envía el Worker) y reportaba 4 con 2 Workers | Sin cambio en el diagrama. En `balance-distribuida.csv`, descartar la columna de Workers de las corridas anteriores a esa fecha |

## 3. Detalles de diseño que el diagrama no puede mostrar (para el informe, no para el diagrama)

- **ACK después del fsync.** El productor recibe el ACK cuando el diario de la cola se escribió a disco (confirmación en grupo: un fsync atiende a todos los mensajes que esperan). Es lo que da "lo confirmado nunca se pierde".
- **Consumidores competitivos con críticos primero.** Los `IngestWorker` toman primero `eventos-criticos`. El plazo de proceso (30 s) devuelve a la cola lo que un worker no confirma; tras 5 intentos va a `mensajes-muertos`.
- **Idempotencia.** `(meter_id, ts)` en lecturas (`ON CONFLICT DO NOTHING ... RETURNING` distingue nuevas de duplicadas), y `(meter_id, ts, evento)` en alarmas. Una reentrega solo asegura la alarma.
- **Estado del transformador en memoria con bloqueos ordenados** en `ProcesadorEventos`; el estado se guarda en lote en `RepositorioAMI`; `NotificadorEstados` resincroniza con la base cada 30 s porque los avisos de IceStorm no garantizan entrega.
- **Cambio de alarma con compare-and-set** (`Abierta → Atendida → Normalizada`): dos operadores no pisan la misma alarma.
- **Proxy de protección y caché** en el gateway: sesión y rol por operación, y caché de 60 s de indicadores (36,7 ms → 2,9 ms medidos).
- **Comparación con el monolito.** El cálculo es el mismo (`MAX − MIN` por medidor y mes, mismo umbral del 8 % y tolerancia del 0,01 %), pero hay dos diferencias: el reparto Master/Worker y la fuente columnar de cada Worker. Para aislar el efecto de la arquitectura, comparar también con `worker.fuente: remota` (lectura desde N3). Desglose en `docs/RENDIMIENTO.md`.

## 4. Documentos del repositorio que contradicen el diagrama y se corrigieron o hay que corregir

| Archivo | Estado |
|---|---|
| `src/arquitectura-distribuida/README.md`, `src/README.md`, `src/arquitectura-distribuida/config/arquitectura.yaml` | Reescritos con el diagrama del PDF (5 nodos, puertos 10100, 10200, 10300, 10443) |
| `AGENTS.md` (D9, D13, P7) | Actualizado: P7 resuelta (IceStorm real + cola durable propia) y estado de F9 |
| `CAMBIOS_DEPLOYMENT_PROYECTO_FINAL.md` | **Obsoleto** respecto al PDF vigente (describe otra versión de 5 nodos con Fork/Join en "Analítica", puertos 9000/10000/10001 y `BusEventosAMI`). Se dejó un aviso al inicio; si se conserva para el informe, rehacerlo con las secciones 1 y 2 de este documento |
| `README.md` raíz (esquema de arquitectura, tabla de patrones, estado, sección 6) | Actualizar con los nodos N1 a N5 y los puertos del PDF |
| `docs/diagramas/deployment/Deployment_5_nodos_patrones.png` y los diagramas de la carpeta `borradores` | Versión anterior; usar únicamente `Deployment proyecto.pdf` (o el `.vpp`) como fuente |

## 5. Lista de verificación para editar el `.vpp`

- [ ] Borrar `usage` API Gateway → `ITimeSeriesStore` (21) y `RepositorioConfig` → `IconfigStore` (23).
- [ ] Mover el `usage` de `ITimeSeriesStore` de `IngestWorker` a `PersistirDatagramas` (22).
- [ ] Agregar `usage` `ControladorWeb` → `IMessageProducer` (4).
- [ ] N3: entorno PostgreSQL, artefactos y enlace JDBC; enlace JDBC desde `LectorDataSet` (1 y 13).
- [ ] Puertos de IceStorm (10101, 10102; nota 10199) y puerto 10400 en N5 (2 y 3).
- [ ] Callback `IStateObserver` del dashboard sobre la conexión SSL y página local 8081 (5 y 6).
- [ ] N1: artefacto del diario del emisor y nota "solo eventos críticos" (12).
- [ ] Artefactos de colas, certificados y `arquitectura.yaml`; nota del jar único (7, 8, 10, 26).
- [ ] Notas de `IRecepcionDatagramas` y multiplicidad (25 y 27).
- [ ] N6: componente `AlmacenColumnar` y su artefacto; nota del Master/Worker en N4 y del worker de críticos (28 a 30).
- [ ] Puertos de los Workers (10310, 10311) y del colector (10300) en los enlaces N4 ↔ N6 (32 y 33).
- [ ] Corregir las erratas de los rótulos (18) y exportar de nuevo el PDF a `docs/diagramas/deployment/`.
