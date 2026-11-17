# Código fuente

Tres módulos independientes que comparten únicamente el contrato del datagrama R12.

```text
src/
├── settings.gradle, build.gradle    Build de Gradle: un subproyecto por módulo, configuración común
├── gradlew, gradle/wrapper/         Wrapper de Gradle 8.12
├── contrato/AMI.ice                 Contrato R12 en Slice (ZeroC Ice 3.7)
├── monolito-base/                   Implementación de línea base para la comparación
├── arquitectura-distribuida/        Implementación refinada con los patrones (pendiente)
└── simulador-ami/                   Generador de carga con dispositivos simulados
```

## Reglas entre módulos

- El simulador no importa código de ninguna implementación; solo se comunica por red (Ice).
- Las dos implementaciones no comparten lógica de negocio. Lo único común es `contrato/AMI.ice`, que cada módulo compila por su cuenta con `slice2java` (tarea `compilarSlice`).
- Cada módulo tiene su propio `build.gradle`, su configuración YAML y su README.

## Puertos

| Puerto | Componente | Módulo |
|---|---|---|
| 9000/tcp | Ingesta de datagramas (Ice, `IRecepcionDatagramas`) | Ambos |
| 8080/tcp | Consola del monolito (HTTP, polling) | Monolito |
| 10000/tcp | Bus de eventos entre ingesta y servidor COD (Ice) | Distribuida |
| 10001/tcp | Analítica anual: ejecución del balance e indicadores (Ice) | Distribuida |
| 8443/tcp | Consola del COD (HTTPS y WebSocket seguro). En el diagrama es 443; en la U se usa 8443 porque sin `sudo` no se pueden abrir puertos menores que 1024 | Distribuida |
| 5432/tcp | PostgreSQL | Ambos |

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
