# Arquitectura distribuida

Implementación refinada que aplica los patrones de la Fase 2 sobre el Deployment UML 2.5 de 5 nodos (`docs/diagramas/deployment/Deployment_5_nodos_patrones.png`). Todo el middleware es **ZeroC Ice 3.7**; el Broker se implementa como patrón sobre Ice, sin productos externos de mensajería. Cada patrón debe ser reconocible en el código y no solo en el diagrama.

**Estado:** pendiente. Se planifica cuando el monolito base termine su despliegue en la U (fase F9 de `AGENTS.md`).

## Nodos y componentes

| Nodo | Componentes | Patrón | Comunicación |
|---|---|---|---|
| 1. Ingesta y mensajería | `ReceptorDatagramasAMI`, `DecodificadorDatagramas`, `BusEventosAMI` | Reliable Messaging (receptor), Broker, Asynchronous Queuing | Ice `tcp :9000` (entrada), Ice `tcp :10000` (bus) |
| 2. Servidor de procesamiento y supervisión COD (2 réplicas) | `ClasificadorEventosRed`, `CalculadorEstadoRed`, `GestorCicloAlarmas`, `PublicadorTiempoReal`, `GestorZonasOperador`, `ServicioMapaGeorreferenciado`, `GestorTopologiaRed`, `GestorSesionesAutenticacion`, `GestorUsuariosRoles` | Consumidor idempotente, Observer, MVC | Ice `:10000`, HTTPS + WSS `:8443`, JDBC `:5432` |
| 3. Analítica anual | `CalculadorBalanceEnergetico`, `ServicioAnaliticaPerdidas`, `ImportadorDatosPiloto` | Fork/Join, sujeto real del Proxy | Ice `tcp :10001`, JDBC `:5432` |
| 4. Servidor de base de datos | `RepositorioSeriesTiempo`, `AlmacenHistoricoParticionado` | Persistencia particionada por mes | JDBC `:5432` |
| 5. Gateway de APIs en DMZ | `APIServiciosExternos` | Proxy (protección y caché) | HTTPS para terceros, Ice `:10001` hacia el sujeto real |

## Mapa de patrones a código

| Patrón | Clase o paquete esperado |
|---|---|
| Broker | `BusEventosAMI` con `IPublicacionEventos` e `ISuscripcionEventos` |
| Asynchronous Queuing | Colas durables `telemetria` y `eventos-criticos`, y cola de mensajes muertos (`colas-ami.json`) |
| Reliable Messaging | `ReceptorDatagramasAMI` (ACK después de guardar en el bus), reintento del emisor, consumidores idempotentes |
| Producer-Consumer + Thread pool | Receptor como productor; `ClasificadorEventosRed` y `CalculadorEstadoRed` como consumidores con pool |
| Observer | `PublicadorTiempoReal` (sujeto), `GestorZonasOperador` (registro de suscripciones), `ConsolaWebCOD` (observador) |
| MVC | `ServicioMapaGeorreferenciado` (controlador), `GestorTopologiaRed` (modelo), consola web (vista) |
| Proxy | `APIServiciosExternos` y `ServicioAnaliticaPerdidas`, ambos con `IConsultaIndicadores` |
| Fork/Join | `CalculadorBalanceEnergetico` sobre `ForkJoinPool`, una tarea por mes y bloque de transformadores |

## Reglas de diseño

1. Mismo contrato que el monolito: `src/contrato/AMI.ice`, `IRecepcionDatagramas` en `tcp :9000`. El simulador no cambia.
2. Entrega al menos una vez con consumidores idempotentes: clave `(meter_id, timestamp)` para lecturas y `(meter_id, timestamp, event_code)` para alarmas.
3. El ACK se envía después de guardar en el bus, nunca antes.
4. Los eventos críticos usan cola durable, reintento exponencial y cola de mensajes muertos.
5. Las réplicas del servidor COD no comparten estado en memoria.
6. La tabla histórica se particiona por mes.
7. Las tareas de Fork/Join no se coordinan entre sí; el `join` agrega por circuito.

## Decisión pendiente

Si el `BusEventosAMI` se construye sobre IceStorm o como servicio Ice propio. IceStorm no ofrece colas durables, así que la durabilidad tendría que construirse aparte (decisión P7 de `AGENTS.md`).

## Configuración

Toda la configuración está en `config/arquitectura.yaml`, organizada por nodo.

## Comportamiento esperado

| Escenario | Comportamiento |
|---|---|
| Carga nominal | Latencia estable, sin pérdida de datos y notificación inmediata a las consolas |
| Ráfaga | La cola absorbe el pico y no se pierden lecturas |
| Fallo de un consumidor o del servidor COD | Los eventos quedan en la cola durable y se procesan al recuperarse |
| Análisis anual | El balance termina antes que en el monolito y con el mismo resultado |
