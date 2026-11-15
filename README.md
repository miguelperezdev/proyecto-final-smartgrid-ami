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
| Integrantes | Danna Isabel Zambrano Sánchez (A00404131) · Miguel Perez (A00407054) · Daniel Nastul (A00407233) |

## Estado del proyecto

| Entregable | Estado |
|---|---|
| Fase 1. Retroalimentación de CUC y Deployment, drivers y escenarios QAW | Completada |
| Fase 2. Estilos y patrones arquitectónicos | Completada |
| Fase 3. Diagramas UML 2.5 (CUC y Deployment) | Completada; Deployment de 5 nodos en revisión |
| Fase 4. Implementación monolítica y distribuida | Pendiente |
| Simulador concurrente de dispositivos AMI | Pendiente |
| Análisis del año de mediciones y detección de pérdidas | Pendiente |
| Consola de monitoreo en tiempo real | Pendiente |
| Validación experimental comparativa | Pendiente |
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

```text
Smart Meter / Macromedidor -> Colector de borde -> Nodo de ingesta -> Broker (colas durables) -> Procesamiento en tiempo real
                                                                          |
                                                                          +-> Series de tiempo (PostgreSQL)
                                                                          |
                                                                          v
                                                     Servidor de aplicaciones del COD
                                                     MVC + Observer por zona, WebSocket seguro
                                                                          |
                                        +---------------------------------+---------------------------------+
                                        v                                 v                                 v
                                 Estaciones del COD              Maestro de analítica           Gateway de APIs (Proxy)
                                                                          |
                                                                          v
                                                                 Trabajadores de balance
                                                                          |
                                                                          v
                                                                 Resultados por transformador y circuito
```

| Patrón | Rol en la solución |
|---|---|
| Broker | Desacopla ingesta, procesamiento y supervisión mediante un bus de eventos |
| Asynchronous Queuing | Absorbe picos de tráfico con colas durables |
| Reliable Messaging | Garantiza la entrega de datagramas y eventos críticos con ACK y reintento |
| Observer | Notifica a las consolas suscritas por zona cuando cambia el estado de la red |
| MVC | Separa vista, control y modelo en la consola del COD |
| Proxy | Protege los servicios internos mediante un gateway en la DMZ |
| Maestro-trabajadores | Divide el balance anual en tareas por transformador y mes |

La justificación completa está en la Fase 2 del informe.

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
│   ├── monolito-base/                          Implementación monolítica de línea base
│   ├── arquitectura-distribuida/               Implementación distribuida con patrones
│   └── simulador-ami/                          Simulador concurrente de dispositivos
│
└── data/
    ├── README.md                               Descripción y carga del dataset
    ├── raw/                                    Dataset anual completo (no se versiona)
    └── sample/                                 Muestra pequeña para pruebas
```

## Tecnologías

| Capa | Tecnología |
|---|---|
| Lenguaje y runtime | Java 21 |
| Construcción | Gradle 8.12 |
| Mensajería | Broker AMQP (RabbitMQ o ActiveMQ Artemis) |
| Persistencia | PostgreSQL 16 |
| Tiempo real | WebSocket seguro |
| Procesamiento paralelo | ForkJoinPool |
| Contenedores | Docker y Docker Compose (opcional) |

Las decisiones se documentan como patrones; la tecnología concreta se eligió para que las tres implementaciones sean comparables.

## Requisitos

- Java JDK 21
- Gradle 8.12 o el wrapper de cada módulo
- PostgreSQL 16 o superior
- Broker AMQP
- Docker y Docker Compose (opcional)
- Python 3.13 (gráficas de resultados)

## Puesta en marcha

Los módulos de `src/` están en construcción. Los comandos se habilitan cuando el módulo correspondiente esté implementado.

### 1. Dataset

Copiar el dataset entregado por los profesores en `data/raw/` y revisar el formato esperado en `data/README.md`.

### 2. Base de datos

```bash
createdb ami_monolito
createdb ami_series
createdb ami_cod
```

### 3. Monolito base

```bash
cd src/monolito-base
./gradlew run --args="--config config/application.yaml"
```

Ingesta en el puerto 9000, consola en el puerto 8080 y PostgreSQL en el puerto 5432.

### 4. Arquitectura distribuida

```bash
cd src/arquitectura-distribuida
./gradlew run --args="--config config/arquitectura.yaml"
```

Puertos: ingesta 9000, broker 5672, aplicación 443, analítica 7000 y PostgreSQL 5432. El detalle está en `src/arquitectura-distribuida/README.md`.

### 5. Simulador

```bash
cd src/simulador-ami
./gradlew run --args="--config config/simulacion.yaml --target monolith"
./gradlew run --args="--config config/simulacion.yaml --target distributed"
```

## Contrato del datagrama R12

Todos los módulos comparten el mismo datagrama. Si el simulador y las dos implementaciones no usan el mismo formato, la comparación experimental no es válida.

| Campo | Tipo | Descripción |
|---|---|---|
| meter_id | texto | Identificador del medidor o macromedidor |
| transformer_id | texto | Transformador al que pertenece |
| timestamp | fecha ISO-8601 | Instante de la lectura con zona horaria |
| voltage_rms | número | Tensión RMS en voltios |
| active_power | número | Potencia activa en kW |
| cumulative_kwh | número | Energía acumulada en kWh |
| event_code | enumerado | NORMAL, VOLTAGE_DIP, OVERLOAD, LAST_GASP, TAMPER |

Los eventos LAST_GASP y TAMPER son críticos: el receptor debe confirmar con ACK y el emisor debe reintentar si no recibe respuesta. La entrega es al menos una vez y los consumidores deben ser idempotentes usando la clave `(meter_id, timestamp)`.

## Dataset y cálculo de pérdidas

Para cada transformador Tk y cada mes:

```text
Pérdida mensual(Tk, mes) = E_macromedidor(Tk, mes) - suma de E_smartmeter(m, mes)
% Pérdidas(Tk, mes) = Pérdida mensual(Tk, mes) / E_macromedidor(Tk, mes) * 100
```

El resultado se agrega por circuito y se clasifica como crítico cuando supera el umbral configurado. El valor inicial propuesto es 8 % y se ajusta con el dataset real.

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

Universidad Icesi · Facultad de Ingeniería, Diseño y Ciencias Aplicadas · Departamento de Computación y Sistemas Inteligentes · 2026-2.
