# Proyecto Final: Arquitectura Smart Grid AMI

Refinamiento arquitectónico del sistema de operación, telemetría masiva y balance energético AMI del Centro de Operación y Distribución (COD) de Cali. El proyecto parte de la arquitectura funcional del Parcial 2, aplica la retroalimentación sobre los diagramas CUC y Deployment, prioriza los drivers de arquitectura con escenarios QAW, integra patrones de diseño y compara experimentalmente una implementación monolítica de línea base con la arquitectura distribuida refinada.

## Información académica

| Campo | Detalle |
|---|---|
| Asignatura | Ingeniería de Software IV (09775 - TIC) |
| NRC | 10865 |
| Periodo | 2026-2 |
| Profesores | Alejandro Muñoz Bravo · Alejandro Peñaranda Agudelo |
| Universidad | Universidad Icesi — Facultad de Ingeniería, Diseño y Ciencias Aplicadas |
| Integrantes | Danna Isabel Zambrano Sánchez (A00404131) · Miguel Perez (A00407054) · Daniel Nastul (A00407233) · Jose David Valdés Velasco (A00408018) |

## Estado del proyecto

| Entregable | Estado |
|---|---|
| Fase 1. Retroalimentación de CUC y Deployment, drivers y escenarios QAW | Completada |
| Fase 2. Estilos y patrones arquitectónicos | Completada |
| Fase 3. Diagramas UML 2.5 (CUC y Deployment) | Completada; ajustes finales del Deployment en `docs/CAMBIOS_AL_DEPLOYMENT.md` |
| Fase 4. Implementación monolítica (`src/monolito-base`) | Implementada y validada contra la referencia (enero, 80 transformadores) |
| Fase 4. Implementación distribuida (`src/arquitectura-distribuida`) | Implementada, desplegada en la U (`205m05`) con Master/Worker y validada 192/192 |
| Simulador concurrente de dispositivos AMI (`src/simulador-ami`) | Medidores y macromedidores implementados; la terminal de campo es un cliente aparte de la distribuida (`terminal`) |
| Análisis del año de mediciones y detección de pérdidas | Monolito (secuencial) y distribuida (Master/Worker), ambos validados 192/192 |
| Consola de monitoreo en tiempo real | Monolito por polling; distribuida por Observer (IceStorm y callback al dashboard) |
| Validación experimental comparativa | Completada: protocolo, tablas, gráficas, balance energético y conclusiones en [`docs/experimentos/comparacion-20261129/`](docs/experimentos/comparacion-20261129/README.md) |
| Informe en PDF | Generado; se actualiza con cada cambio |

## Descripción del sistema

El COD de Cali opera una red AMI que recibe telemetría de medidores inteligentes, macromedidores de transformador y terminales portátiles de campo. El sistema debe:

1. Recibir y procesar datagramas en tiempo real, incluso durante ráfagas masivas.
2. Garantizar la entrega de señales críticas como Last Gasp o alarmas de fraude.
3. Notificar en tiempo real a los 30 operadores del COD según su zona.
4. Calcular el balance energético mensual de un año de mediciones y detectar pérdidas no técnicas.
5. Exponer servicios a terceros mediante un gateway seguro.
6. Permitir la evolución tecnológica sin rehacer la arquitectura.

## Arquitectura

Arquitectura distribuida refinada: Deployment UML 2.5 de **5 nodos** (`docs/diagramas/deployment/Deployment proyecto.pdf`, modelo `docs/diagramas/deployment/DeploymentProyecto.vpp`). Todo el middleware es **ZeroC Ice 3.7**; el Broker es **IceStorm** bajo IceBox y las colas durables son un servicio propio (`MessageQueue`). Lo implementado y lo que el diagrama aún debe reflejar está en `docs/CAMBIOS_AL_DEPLOYMENT.md`.

```text
[N1] Borde AMI (SISD)       SimuladorAMI (medidores, macromedidores, terminales)
        |  Ice TCP 10100  (datagrama R12, ACK tras el fsync)
        v
[N2] Ingesta y mensajería   MessageQueue (colas durables) -> IngestWorker {1..N} -> PersistirDatagramas
     (MIMD)                  ProcesadorEventos -> IceStorm (IceBox, tópico estados-red)
        |  Ice TCP 10200                                   |  aviso (oneway)
        v                                                  v
[N3] Almacenamiento (MIMD)                      [N5] Servidor de aplicación (MIMD)
     RepositorioAMI, RepositorioConfig               APIGateway (Proxy), GestorAutenticacion,
     PostgreSQL (histórico por mes)                  ControladorWeb, NotificadorEstados (Observer)
        ^  Ice TCP 10200 / JDBC                          |  Ice SSL 10443
        |                                                v
[N4] Master analítico (MIMD)  MotorPerdidas (Master)    DashboardCOD (MVC) | TerminalCampo | ClienteApiExterno
        ^  Ice TCP 10300 <- N5;  ITaskAssign 10310.. / IResultCollector 10300
        v
[N6] Worker analítico {1..N} (MIMD)  WorkerPerdidas, LectorDataSet + columnar  -- IDataReader 10200 --> N3
```

| Patrón | Rol en la solución | Dónde |
|---|---|---|
| Broker | Desacopla el procesamiento de los consumidores de estado | IceStorm (N2), tópico `estados-red` |
| Asynchronous Queuing | Absorbe picos con colas durables en disco | `MessageQueue` (N2): `telemetria`, `eventos-criticos`, `mensajes-muertos` |
| Reliable Messaging | ACK después del fsync, reintentos, cola de muertos, consumidores idempotentes | `MessageQueue`, `IngestWorker`, `RepositorioAMI` |
| Competing Consumer + Thread pool | Varios workers toman de la cola a su ritmo, los críticos primero; el simulador es el productor | `IngestWorker`, `SimuladorAMI` |
| Observer | Avisa a los dashboards suscritos por zona cuando cambia el estado de la red | `ProcesadorEventos` → IceStorm → `NotificadorEstados` → `DashboardCOD` |
| MVC | Separa vista, control y modelo | `DashboardCOD` / `ControladorWeb` / `ProcesadorEventos` y `RepositorioAMI` |
| Proxy | Protege (sesión y rol) y cachea frente al sujeto real con la misma interfaz | `APIGateway` → `ControladorWeb` |
| Master/Worker | Reparte el balance anual en tareas (mes × bloque de transformadores) entre procesos Worker y reasigna las que no se entregan | `MotorPerdidas` (N4) y `WorkerPerdidas` (N6) |

El **monolito base** resuelve las mismas funciones en un solo proceso y sin ninguno de esos patrones arquitectónicos: es el control experimental. La justificación completa está en la Fase 2 del informe.

## Estructura del repositorio

```text
.
├── README.md
├── .gitignore
├── .gitattributes
│
├── docs/
│   ├── Informe Arquitectura SmartGrid AMI.docx    Fuente editable del informe
│   ├── Informe Arquitectura SmartGrid AMI.pdf     Documento entregable
│   ├── enunciado/                                 Enunciado oficial del proyecto
│   ├── diagramas/
│   │   ├── cuc/                                   Diagrama de casos de uso contextual
│   │   ├── deployment/                            Diagrama de despliegue
│   │   └── avance/                                Versiones de trabajo fechadas
│   ├── anexos/
│   │   └── Anexo_IAG.md                           Declaración de uso de IA y registro de prompts
│   ├── borradores/                                Versiones anteriores del informe y del modelo
│   └── parcial2-base/                             Insumos del Parcial 2
│
├── model/
│   └── SmartGrid AMI Architecture.vpp          Proyecto de Visual Paradigm con los diagramas UML
│
├── src/
│   ├── settings.gradle, build.gradle, gradlew  Build de Gradle con un subproyecto por módulo
│   ├── contrato/AMI.ice                        Contrato R12 en Slice (lo único que comparten los módulos)
│   ├── monolito-base/                          Implementación monolítica de línea base
│   ├── arquitectura-distribuida/               Implementación distribuida con patrones
│   └── simulador-ami/                          Simulador concurrente de dispositivos
│
└── data/
    ├── README.md                               Descripción y carga del dataset
    ├── raw/                                    Muestras grandes extraídas del dataset (no se versionan)
    └── sample/                                 Muestra pequeña para pruebas
```

## Tecnologías

| Capa | Tecnología |
|---|---|
| Lenguaje y runtime | Java 21 |
| Construcción | Gradle 8.12 (un jar ejecutable con dependencias por módulo) |
| Middleware y mensajería | ZeroC Ice 3.7.10 (contrato en Slice); IceStorm como Broker y colas durables propias sobre Ice |
| Persistencia | PostgreSQL 16 o superior |
| Lectura del dataset | DuckDB JDBC (Parquet y CSV) y `COPY` de PostgreSQL |
| Tiempo real | Monolito: HTTP con polling. Distribuida: callback Ice bidireccional sobre SSL (Observer) |
| Procesamiento paralelo | Master/Worker sobre Ice, con un pool de hilos en cada Worker (solo en la distribuida) |

No se usan productos que no se vieron en clase (Kafka, RabbitMQ, Spark, etc.): las decisiones se expresan como patrones y la tecnología es la misma en las dos implementaciones para que sean comparables.

## Requisitos

| Para | Qué hace falta |
|---|---|
| Compilar (portátil) | Java 21, Gradle 8.12 (o `src/gradlew`) y `slice2java` de ZeroC Ice 3.7 |
| Ejecutar (PC de la U) | Java 21 y PostgreSQL (se puede levantar sin `sudo` con `src/monolito-base/scripts/postgres-usuario.sh`) |
| Gráficas de resultados | Python 3 |

## Puesta en marcha

El paso a paso detallado está en el README de cada módulo y el despliegue en la PC de la U en `AGENTS.md` (Parte II, D7).

### 1. Dataset

Las muestras se extraen en la PC de la U (ver `AGENTS.md`, Parte I) y se dejan en `data/raw/muestra_ami/`. El formato está en `data/README.md`.

### 2. Compilar

```bash
cd src
gradle test shadowJar          # o ./gradlew test shadowJar
```

### 3. Base de datos (sin sudo)

```bash
cd src/monolito-base
scripts/postgres-usuario.sh iniciar     # clúster en ~/ami_miguel/pgdata, usuario ami, bases ami_monolito, ami_series, ami_cod
```

### 4. Monolito base

```bash
cd src/monolito-base
JAR=build/libs/monolito-base-0.1.0-all.jar
java -jar $JAR importar --config config/application.yaml --origen ../../data/raw/muestra_ami/mes_2025-01
java -jar $JAR balance  --config config/application.yaml --anio 2025
java -jar $JAR validar  --config config/application.yaml --referencia ../../data/raw/muestra_ami/mes_2025-01/balance_mensual_referencia.csv
scripts/iniciar.sh      # ingesta Ice en :9000 y consola en http://localhost:8080
scripts/detener.sh
```

### 5. Simulador

```bash
cd src/simulador-ami
java -jar build/libs/simulador-ami-0.1.0-all.jar --config config/simulacion.yaml --target monolith --modo nominal --duracion 60
java -jar build/libs/simulador-ami-0.1.0-all.jar --config config/simulacion.yaml --target monolith --modo rafaga --tasa 2000
```

### 6. Arquitectura distribuida

Mismo contrato (`src/contrato/AMI.ice`) y mismo simulador que el monolito; cambia el destino (puerto 10100). Pruebas, certificados, arranque de los nodos, balance, experimentos y despliegue en las PC de la U por ZeroTier: `docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md` y `src/arquitectura-distribuida/README.md`.

```bash
cd src/arquitectura-distribuida
scripts/generar-certificados.sh && scripts/postgres-usuario.sh iniciar
scripts/importar.sh --origen ../../data/raw/muestra_ami/anual_16_transformadores --reemplazar
scripts/iniciar-todo.sh                          # IceStorm + nodos 3, 2, 4 y 5
java -jar ../simulador-ami/build/libs/simulador-ami-0.1.0-all.jar --config ../simulador-ami/config/simulacion.yaml --target distributed --modo rafaga --tasa 1000 --duracion 60
java -jar build/libs/arquitectura-distribuida-0.1.0-all.jar dashboard --config config/arquitectura.yaml   # http://127.0.0.1:8081
```

## Contrato del datagrama R12

Todos los módulos comparten el mismo datagrama, definido en Slice en `src/contrato/AMI.ice` (`struct Datagrama` e interfaz `IRecepcionDatagramas`). Si el simulador y las dos implementaciones no usan el mismo formato, la comparación experimental no es válida.

| Campo | Tipo | Descripción |
|---|---|---|
| meter_id | texto | Identificador del medidor o macromedidor |
| transformer_id | texto | Transformador al que pertenece |
| timestamp | instante | En Slice viaja como milisegundos desde época (`timestampMs`). El dataset no trae zona y se interpreta en `America/Bogota` |
| voltage_rms | número | Tensión RMS en voltios |
| active_power | número | Potencia activa en kW |
| cumulative_kwh | número | Energía acumulada en kWh |
| event_code | enumerado | NORMAL, VOLTAGE_DIP, OVERLOAD, LAST_GASP, TAMPER |

Cada envío recibe un `Ack` con resultado `Aceptado`, `Duplicado` o `Rechazado`, y el ACK se emite solo después de guardar. Los eventos LAST_GASP y TAMPER son críticos: el emisor los reintenta con espera exponencial hasta recibir ACK. La entrega es al menos una vez y los consumidores son idempotentes con la clave `(meter_id, timestamp)` para lecturas y `(meter_id, timestamp, event_code)` para alarmas.

## Dataset y cálculo de pérdidas

Para cada transformador Tk y cada mes:

```text
Pérdida mensual(Tk, mes) = E_macromedidor(Tk, mes) - suma de E_smartmeter(m, mes)
% Pérdidas(Tk, mes) = Pérdida mensual(Tk, mes) / E_macromedidor(Tk, mes) * 100
```

La energía mensual de cada medidor es `MAX − MIN` de su energía acumulada en el mes. El resultado se agrega por circuito y se clasifica como crítico cuando supera el umbral configurado (8 %). Con el dataset real los porcentajes se agrupan en 3.01–3.64 % y 16.71–25.24 %, así que cualquier umbral entre esas bandas reproduce la referencia; el 8 % ya está validado (ver `AGENTS.md`). Un circuito es crítico si su porcentaje agregado supera el umbral o si tiene al menos un transformador crítico ese mes.

## Estructura del informe

| Sección | Contenido | Peso en la rúbrica |
|---|---|---|
| 1 | Retroalimentación aplicada en CUC y Deployment | 15 % |
| 2 | Drivers de arquitectura, escenarios QAW y trade-offs | 15 % |
| 3 | Estilos y patrones arquitectónicos | 25 % |
| 4 | Vistas UML 2.5: CUC y Deployment | 25 % |
| 5 | Diseño experimental, resultados y conclusiones | 35 % |
| Anexo IAG | Declaración de uso de IA y registro de prompts | — |

La Sección 5 debe incluir: protocolo y entorno de pruebas, escenarios de carga y fallos inducidos, definición de métricas, resultados en tiempo real, resultados del análisis anual, análisis crítico, conclusiones y limitaciones.

## Convenciones

- Commits en formato `Tipo(Alcance): descripción`, por ejemplo `Docs(Informe): agrega resultados de la Fase 4`.
- Trabajo en ramas `feat/...`, `fix/...` o `docs/...`; `main` se mantiene estable.
- Los diagramas se editan en `model/SmartGrid AMI Architecture.vpp` y se exportan a `docs/diagramas/` en PNG de alta resolución y SVG.
- El dataset completo no se versiona; la muestra pequeña sí.
- Cada tabla o figura del informe debe poder rastrearse a un archivo del repositorio.

## Equipo

| Integrante | Código |
|---|---|
| Danna Isabel Zambrano Sánchez | A00404131 |
| Miguel Perez | A00407054 |
| Daniel Nastul | A00407233 |
| Jose David Valdés Velasco | A00408018 |

Universidad Icesi · Facultad de Ingeniería, Diseño y Ciencias Aplicadas · Departamento de Computación y Sistemas Inteligentes · 2026-2.
