# Monolito base

Implementación de referencia para la comparación experimental. Es un solo proceso, con procesamiento síncrono, sin broker, sin colas y sin réplicas. Debe cumplir las mismas funciones que la arquitectura distribuida para que la comparación sea válida.

## Responsabilidades

1. Recibir datagramas R12 por TCP en el puerto 9000 y responder con ACK.
2. Validar y guardar cada lectura en PostgreSQL.
3. Actualizar el estado de la red en el mismo flujo de procesamiento.
4. Exponer la consola en el puerto 8080 con consulta periódica del estado.
5. Calcular el balance energético anual de forma secuencial.
6. Clasificar transformadores y circuitos críticos según el umbral configurado.
7. Registrar latencia, throughput y tasa de éxito de la corrida.

## Estructura

```text
monolito-base/
├── build.gradle
├── config/application.yaml
└── src/main/java/co/edu/icesi/ami/monolito/
    ├── ingesta/         Servidor TCP y decodificación del datagrama
    ├── dominio/         Lectura, transformador, circuito y alarma
    ├── persistencia/    Repositorio JDBC
    ├── analitica/       Balance anual secuencial
    └── consola/         API y consulta periódica
```

## Ejecución

```bash
createdb ami_monolito
./gradlew run --args="--config config/application.yaml"
```

## Reglas de diseño

- Un solo proceso y un solo nodo.
- Sin colas ni mensajería asíncrona.
- La consola consulta el estado cada cierto tiempo, no recibe notificaciones.
- La analítica recorre los datos de forma secuencial.

La simplicidad es intencional: esta implementación representa el costo de no distribuir.
