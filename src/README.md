# Código fuente

El proyecto tiene tres módulos independientes que comparten el mismo contrato de datagrama.

```text
src/
├── monolito-base/              Implementación de línea base para la comparación
├── arquitectura-distribuida/   Implementación refinada con los patrones
└── simulador-ami/              Generador de carga con dispositivos simulados
```

## Reglas entre módulos

- El simulador no importa código de ninguna implementación; solo se comunica por red.
- Las dos implementaciones no comparten lógica de negocio, únicamente el formato del datagrama.
- Cada módulo tiene su propio build, su configuración y su README.

## Puertos

| Puerto | Componente |
|---|---|
| 9000/tcp | Ingesta de datagramas |
| 5672/tcp | Broker AMQP |
| 443/tcp | Consola del COD (HTTPS y WebSocket seguro) |
| 8080/tcp | API interna y consola del monolito |
| 7000/tcp | Comunicación entre maestro y trabajadores de analítica |
| 5432/tcp | PostgreSQL |

## Convenciones de código

- Java 21 y Gradle 8.12.
- Paquete raíz `co.edu.icesi.ami` seguido del nombre del módulo.
- Configuración en archivos YAML; sin valores fijos en el código.
- Cada módulo debe registrar latencia, throughput y tasa de éxito de los datagramas.

## Construcción

```bash
cd src/<modulo>
./gradlew build
./gradlew test
```
