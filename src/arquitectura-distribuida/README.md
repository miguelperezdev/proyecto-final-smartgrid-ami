# Arquitectura distribuida

Implementación refinada que aplica los patrones definidos en la Fase 2 del informe. Cada patrón debe ser reconocible en el código y no solo en el diagrama.

## Componentes

| Componente | Puerto | Patrón |
|---|---|---|
| Nodo de ingesta | 9000/tcp | Broker y Reliable Messaging |
| Broker AMQP | 5672/tcp | Broker y Asynchronous Queuing |
| Procesamiento en tiempo real | Consume del broker | Broker con ACK manual |
| Servidor de aplicaciones del COD | 443 HTTPS y WSS | MVC y Observer |
| Maestro de analítica | 7000/tcp y 8080/http | Maestro-trabajadores |
| Trabajadores de balance | 7000/tcp | Procesamiento en paralelo |
| PostgreSQL de series de tiempo | 5432/tcp | Persistencia particionada por mes |
| PostgreSQL relacional | 5432/tcp | Topología, estado, usuarios y alarmas |
| Gateway de APIs | 443 | Proxy |

## Mapa de patrones a código

| Patrón | Clase o paquete esperado |
|---|---|
| Broker | BusEventosAMI |
| Asynchronous Queuing | Declaración de colas durables y prefetch |
| Reliable Messaging | EmisorConfiable y ReceptorConAck con reintentos y cola muerta |
| Observer | PublicadorTiempoReal y ConsolaWebCOD |
| MVC | ServicioMapaGeorreferenciado, GestorTopologiaRed y vista web |
| Proxy | APIServiciosExternos con validación de token |
| Maestro-trabajadores | CalculadorBalanceEnergetico y TrabajadorBalance |

## Reglas de diseño

1. Entrega al menos una vez con consumidores idempotentes, usando la clave `(meter_id, timestamp)`.
2. El ACK se envía después de guardar, nunca antes.
3. Los eventos críticos usan colas durables, reintento exponencial y cola de mensajes muertos.
4. Las réplicas del servidor de aplicaciones no comparten estado en memoria.
5. La tabla de lecturas se particiona por mes.
6. Los trabajadores de analítica no se coordinan entre sí; el maestro reparte las tareas.

## Configuración

Toda la configuración está en `config/arquitectura.yaml`, organizada por componente.

## Ejecución

```bash
docker compose up -d broker postgres
./gradlew run --args="--config config/arquitectura.yaml"
```

## Comportamiento esperado

| Escenario | Comportamiento |
|---|---|
| Carga nominal | Latencia estable, sin pérdida de datos y notificación inmediata a las consolas |
| Ráfaga | La cola absorbe el pico y no se pierden lecturas |
| Fallo del broker | Los eventos críticos se retienen y se reintentan al recuperar el servicio |
| Análisis anual | El balance termina antes que en el monolito y con el mismo resultado |
