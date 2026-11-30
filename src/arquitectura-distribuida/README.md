# Arquitectura distribuida

Implementación del Deployment UML 2.5 de 5 nodos (`docs/diagramas/deployment/Deployment proyecto.pdf`, modelo editable `docs/diagramas/deployment/DeploymentProyecto.vpp`) sobre **ZeroC Ice 3.7.10**. El Broker es **IceStorm** (corre bajo IceBox, como indica el diagrama); las colas durables son un servicio propio (`MessageQueue`). Todo sale en un solo jar con un comando por nodo y por cliente.

**Estado:** implementada y verificada en el portátil (ver "Resultados medidos"). Falta correrla en las PC de la U (`docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md`). Lo que se hizo y no está en el diagrama, y cómo corregir el diagrama, está en `docs/CAMBIOS_AL_DEPLOYMENT.md`.

## Nodos, componentes y comandos

| Nodo del diagrama | Componentes | Puertos | Comando |
|---|---|---|---|
| N1 Borde AMI (SISD) | `SimuladorAMI` (módulo `simulador-ami`, el mismo que usa el monolito) | sale a 10100 | `java -jar simulador-ami-*-all.jar` |
| N2 Ingesta y mensajería (MIMD) | `MessageQueue`, `PersistirDatagramas`, `IngestWorker {1..N}`, `ProcesadorEventos`, IceStorm bajo IceBox | Ice TCP 10100 (IceStorm: 10101, 10102, 10199) | `ingesta`, `trabajador`, `scripts/icestorm.sh` |
| N3 Almacenamiento (MIMD) | `RepositorioAMI` (`ITimeSeriesStore`), `RepositorioConfig` (`IConfigStore`), PostgreSQL | Ice TCP 10200, JDBC 5432 | `almacenamiento` |
| N4 Analítica anual (SIMD) | `MotorPerdidas` (`ILossAnalytics`), `LectorDataSet` y `AlmacenColumnar` (`IDataReader`) | Ice TCP 10300 | `analitica`, `columnar`, `balance`, `validar`, `importar` |
| N5 Servidor de aplicación (MIMD) | `APIGateway`, `GestorAutenticacion`, `ControladorWeb`, `NotificadorEstados` | Ice SSL 10443 (interno 10400) | `aplicacion` |
| Dashboard COD | `DashboardCOD` (vista MVC) | página local 8081 | `dashboard` |
| Terminal móvil de campo | `TerminalCampo` | sale a 10443 | `terminal` |
| Consumidor externo | `ClienteApiExterno` | sale a 10443 | `cliente` |

## Mapa de patrones a código

Paquete base `co.edu.icesi.ami.distribuida`.

| Patrón | Dónde está |
|---|---|
| Broker | IceStorm (`scripts/icestorm.sh`, `config/icestorm/*.cfg`); publicador en `ingesta/PublicadorEstados`, suscriptor en `aplicacion/NodoAplicacion` |
| Asynchronous Queuing | `mensajeria/MessageQueue` y `mensajeria/ColaDurable` con diario en disco (`Diario`, fsync en grupo); colas `eventos-criticos`, `telemetria` y `mensajes-muertos` |
| Reliable Messaging | El ACK al productor sale tras el fsync del diario; entrega al menos una vez con plazo de proceso y reintentos; cola de mensajes muertos; consumidor idempotente por `(meter_id, ts)` y alarmas por `(meter_id, ts, evento)` |
| Competing Consumer | `ingesta/IngestWorker` (N hilos, o N procesos con el comando `trabajador`); los críticos se toman primero |
| Observer | Publicador: `ingesta/ProcesadorEventos` → IceStorm. Observador y registro por zona: `aplicacion/NotificadorEstados`. Dashboards: callback bidireccional `clientes/DashboardCOD` |
| MVC | Vista `DashboardCOD` y `resources/dashboard`; controlador `aplicacion/ControladorWeb`; modelo `ProcesadorEventos` y `RepositorioAMI` |
| Proxy | `aplicacion/ApiGateway` ofrece la misma interfaz `IWebController` que el sujeto real `ControladorWeb`; protección (sesión y rol) y caché de indicadores (`cache_s`) |
| Master/Worker | Master: `analitica/MotorPerdidas` y `analitica/CoordinadorBalance` (N4) parten el año en tareas (mes × bloque de transformadores), las asignan por `ITaskAssign` y reciben por `IResultCollector`, con reasignación por plazo. Worker: `worker/WorkerPerdidas` (N6), con pool de hilos y lectura por `worker/LectorDataSet` (`IDataReader` de N3) o `worker/AlmacenColumnar` |
| Producer + Thread pool | Simulador (`simulador-ami`) |

## Contrato

`src/contrato/AMI.ice` (R12, compartido con el monolito y el simulador) y `src/contrato/AMIDistribuida.ice` (interfaces internas del diagrama: `IMessageConsumer`, `IEventProcessor`, `ITimeSeriesStore`, `IConfigStore`, `ILossAnalytics`, `IWebController`, `IAPIGateway`, `IStateStream`, `IStateFeed`, `IStateObserver`, `ISessionAuth`). El monolito y el simulador no compilan el segundo.

## Flujo de un datagrama

```text
Simulador --enviar()--> MessageQueue (fsync del diario) --ACK--> Simulador
                              |
                       IngestWorker (consumidor competitivo)
                              |  1. PersistirDatagramas -> ITimeSeriesStore (idempotente)
                              |  2. ProcesadorEventos: alarma, estado, publica en IceStorm
                              |  3. confirma el mensaje en la cola
IceStorm --> NotificadorEstados (nodo 5) --callback oneway--> DashboardCOD (solo las zonas del operador)
```

## Reglas de diseño

1. Mismo contrato y mismo simulador que el monolito: solo cambia el puerto (9000 monolito, 10100 distribuida).
2. El ACK se envía después de guardar en la cola durable, no antes. Lo confirmado nunca se pierde.
3. Entrega al menos una vez; los duplicados se absorben por idempotencia.
4. Los eventos críticos van primero y se reintentan; lo que agota los reintentos queda en `mensajes-muertos`.
5. El balance es el mismo cálculo que el monolito (`MAX - MIN` de la energía por medidor y mes, en Java). Difieren en el paralelismo y en la fuente: la distribuida reparte el cálculo entre Workers, que usan una copia columnar derivada de PostgreSQL (`worker.fuente`).
6. La tabla histórica `lectura_historica` está particionada por mes (`lectura_historica_YYYY_MM`).
7. Las tareas de los Workers no se coordinan entre sí; el Master junta los resultados (mínimo y máximo por medidor y mes) y agrega por circuito.
8. Sin valores fijos: todo sale de `config/arquitectura.yaml` y cualquier valor se sobrescribe con `AMI_<RUTA>` (por ejemplo `AMI_INGESTA_TIME_SERIES_STORE`).

## Construcción, pruebas y arranque

```bash
cd src
gradle :arquitectura-distribuida:test :arquitectura-distribuida:shadowJar
cd arquitectura-distribuida
scripts/generar-certificados.sh              # una vez: CA y certificado del gateway, en ~/ami_miguel/certificados
scripts/postgres-usuario.sh iniciar          # PostgreSQL en espacio de usuario (nodo 3)
scripts/importar.sh --origen ../../data/raw/muestra_ami/anual_16_transformadores --reemplazar   # en segundo plano: esperar a que termine
scripts/iniciar-todo.sh                      # IceStorm + nodos 3, 2, 4 y 5 en esta PC
(cd ~/ami_miguel && java -jar "$OLDPWD"/build/libs/*-all.jar columnar --config "$OLDPWD"/config/arquitectura.yaml)
```

Los scripts guardan PID en `$AMI_HOME/run` (por defecto `~/ami_miguel`) y nunca usan `pkill`. Detener: `scripts/detener-todo.sh`. Una PC por nodo, balance anual, validación y experimentos: `docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md`.

## Resultados medidos (portátil, 16 hilos, referencia; los del informe salen de la U)

| Medición | Resultado |
|---|---|
| Importación de la muestra anual a tablas particionadas | 151.372.800 filas en 311 s; construir después el almacén columnar, 17 a 18 s |
| Balance anual con el nodo 4 en servicio | 0,06 s con 8 hilos (0,22 s con 1); leyendo de PostgreSQL, 14 a 16 s; el monolito, 113,9 s |
| Validación contra la referencia | 192/192, diferencia máxima 0,0018 % en inyectada y 0,0013 % en registrada; 42 transformador-mes críticos |
| ACK a 2.000/s, cola en disco | p50 449 us, p99 887 us |
| Guardado y procesado sostenido | unas 259.000 lecturas/s con lotes de 100 |
| `kill -9` al nodo 2 en plena carga | 0 confirmados perdidos en tres cargas; 845 de 845 críticos |

Método, desglose de dónde sale cada mejora y limitaciones: `docs/RENDIMIENTO.md`.

## Comportamiento esperado

| Escenario | Comportamiento |
|---|---|
| Carga nominal | Latencia estable, sin pérdida y avisos inmediatos a los dashboards |
| Ráfaga | La cola absorbe el pico; el ACK espera solo al fsync en grupo |
| Caída de un worker o del procesador | Los mensajes sin confirmar vuelven a la cola al vencer el plazo y se procesan al recuperarse |
| Caída del nodo 2 | Lo ya confirmado está en el diario y se reencola al arrancar; el emisor reintenta los críticos |
| Análisis anual | Mismo resultado que el monolito en una fracción del tiempo |
