# Código fuente

Tres módulos independientes que comparten únicamente el contrato del datagrama R12 (`contrato/AMI.ice`).

```text
src/
├── settings.gradle, build.gradle    Build de Gradle: un subproyecto por módulo, configuración común
├── gradlew, gradle/wrapper/         Wrapper de Gradle 8.12
├── contrato/AMI.ice                 Contrato R12 en Slice (ZeroC Ice 3.7), común a los tres módulos
├── contrato/AMIDistribuida.ice      Interfaces internas de la distribuida (solo ese módulo)
├── monolito-base/                   Implementación de línea base para la comparación
├── arquitectura-distribuida/        Implementación de los 5 nodos del Deployment con los patrones
└── simulador-ami/                   Generador de carga con dispositivos simulados
```

## Reglas entre módulos

- El simulador no importa código de ninguna implementación; solo se comunica por red (Ice).
- Las dos implementaciones no comparten lógica de negocio. Lo único común es `contrato/AMI.ice`, que cada módulo compila por su cuenta con `slice2java` (tarea `compilarSlice`).
- Cada módulo tiene su propio `build.gradle`, su configuración YAML y su README.

## Puertos

| Puerto | Componente | Módulo |
|---|---|---|
| 9000/tcp | Ingesta de datagramas del monolito (Ice, `IRecepcionDatagramas`) | Monolito |
| 8080/tcp | Consola del monolito (HTTP, polling) | Monolito |
| 10100/tcp | N2: `MessageQueue` (`IRecepcionDatagramas`, `IMessageConsumer`, `IEventProcessor`) | Distribuida |
| 10200/tcp | N3: `RepositorioAMI` (`ITimeSeriesStore`) y `RepositorioConfig` (`IConfigStore`) | Distribuida |
| 10300/tcp | N4: `MotorPerdidas` (`ILossAnalytics`) | Distribuida |
| 10443/ssl | N5: `APIGateway` y `IStateStream`. En el diagrama es el único puerto SSL; mayor que 1024, no hace falta `sudo` | Distribuida |
| 10101, 10102, 10199/tcp | IceStorm bajo IceBox: gestor de tópicos, publicación y administración | Distribuida |
| 10400/tcp | N5: `NotificadorEstados`, destino de IceStorm (interno) | Distribuida |
| 8081/tcp | Página local del `DashboardCOD` (solo 127.0.0.1) | Cliente |
| 5432/tcp | PostgreSQL (solo localhost, o la PC del nodo 3) | Ambos |

## Convenciones de código

- Java 21 y Gradle 8.12. Paquete raíz `co.edu.icesi.ami` seguido del módulo (`monolito`, `distribuida`, `simulador`); el código generado del contrato queda en `co.edu.icesi.ami.contrato`.
- Nombres de clases, métodos, comentarios y logs en español, sin emojis. Los campos del contrato conservan los nombres de R12.
- Los nombres de componentes del Deployment se usan tal cual cuando hay equivalente (`IRecepcionDatagramas`, `ImportadorDatosPiloto`, ...).
- Configuración en YAML; sin valores fijos en el código.
- Cada módulo registra latencia, throughput y tasa de éxito de los datagramas en `resultados/`.

## Construcción

```bash
cd src
gradle test shadowJar              # todos los módulos; o ./gradlew si hay acceso a services.gradle.org
gradle :monolito-base:shadowJar    # uno solo
```

Los jar quedan en `<modulo>/build/libs/<modulo>-<version>-all.jar` y solo necesitan Java 21 para ejecutarse.
