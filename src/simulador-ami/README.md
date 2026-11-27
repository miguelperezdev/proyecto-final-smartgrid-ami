# Simulador AMI

Generador de carga que emula de forma concurrente medidores inteligentes y macromedidores de transformador. Emite datagramas con el contrato R12 por **ZeroC Ice** (`IRecepcionDatagramas`) y dispara los eventos críticos del proyecto. Las terminales de campo están pendientes (ver la decisión P5 en `AGENTS.md`).

## Independencia de la implementación

El simulador solo se comunica por red y solo comparte con las implementaciones el contrato `src/contrato/AMI.ice`. El parámetro `--target` cambia el destino, no el tráfico generado.

## Dispositivos

| Dispositivo | Eventos que puede emitir | Origen de los identificadores |
|---|---|---|
| Medidor inteligente | NORMAL, VOLTAGE_DIP, OVERLOAD, LAST_GASP, TAMPER | `medidores.csv` de la muestra |
| Macromedidor de transformador | NORMAL, OVERLOAD | `macromedidor_id` de `transformadores.csv` |
| Terminal de campo | NORMAL, TAMPER | Pendiente |

Todos los `meter_id` salen de la topología real de la muestra, así que existen en la implementación destino. Con `anual_16_transformadores` son 128 medidores y 16 macromedidores.

## Cómo genera la carga

| Aspecto | Comportamiento |
|---|---|
| Concurrencia | `hilos` productores; cada uno tiene su grupo de dispositivos (Producer + Thread pool) |
| Tasa | Modo `nominal`: cada dispositivo envía cada `intervalo_ms`. Modo `rafaga`: tasa total `datagramas_por_segundo` durante `duracion_s` |
| Saturación | Si el destino no da abasto, los hilos envían tan rápido como reciben ACK: la tasa real baja y eso es lo que se mide |
| Timestamps | Hora real de envío, estrictamente creciente por dispositivo. Dos corridas nunca repiten la clave `(meter_id, timestamp)` |
| Energía | Cada dispositivo acumula su energía según la potencia generada |
| Eventos | Por probabilidad y, además, `forzar` N eventos críticos repartidos en la corrida |
| Persistencia del emisor | `PersistirDatagramasEmisor`: LAST_GASP y TAMPER se guardan en disco antes de enviarse (ver abajo) |
| Fiabilidad | LAST_GASP y TAMPER se reintentan con espera exponencial hasta recibir ACK; los normales se envían una vez y sin ACK cuentan como perdidos |
| Lotes | `lote: 1` usa `enviar()`; más de 1 usa `enviarLote()` |
| Semilla | `seed` fija las secuencias aleatorias |

## Construcción y ejecución

```bash
cd src
gradle :simulador-ami:shadowJar
cd simulador-ami
JAR=build/libs/simulador-ami-0.1.0-all.jar

java -jar $JAR --config config/simulacion.yaml --target monolith --modo nominal --duracion 60
java -jar $JAR --config config/simulacion.yaml --target monolith --modo rafaga --tasa 2000 --duracion 60 --forzar-last-gasp 20
java -jar $JAR --config config/simulacion.yaml --endpoint "IRecepcionDatagramas:tcp -h 10.147.20.65 -p 9000" --modo rafaga
java -jar $JAR --config config/simulacion.yaml --target distributed --modo rafaga --tasa 1000 --duracion 60     # distribuida: puerto 10100
```

| Opción | Efecto |
|---|---|
| `--target monolith\|distributed` | Usa el proxy de `objetivos` en el YAML |
| `--endpoint PROXY` | Proxy Ice explícito (por ejemplo, la PC de la U por ZeroTier) |
| `--modo nominal\|rafaga` | Ritmo de envío |
| `--duracion S`, `--tasa DPS`, `--hilos N`, `--lote N` | Sobrescriben el YAML |
| `--topologia CARPETA` | Carpeta con `medidores.csv` y `transformadores.csv` |
| `--forzar-last-gasp N`, `--forzar-tamper N` | Eventos críticos garantizados |
| `--reenviar` | Entrega los críticos pendientes del destino y termina (código 1 si queda alguno) |
| `--sin-persistencia` | No guarda los críticos en el emisor |

Durante la ejecución se imprime un resumen cada `intervalo_reporte_s` con enviados, confirmados, rechazados, perdidos, reintentos y críticos confirmados.

## Persistencia del emisor

Componente `PersistirDatagramasEmisor` (interfaz `IPersistEmisor`) del nodo 1.

1. Antes de enviar, los críticos del lote se escriben en `datos/emisor/criticos-<destino>.log` con `fsync`.
2. Con ACK `Aceptado` o `Duplicado` se marcan como confirmados.
3. Lo que quede sin ACK (reintentos agotados o simulador caído) se reenvía al volver a arrancar o con `--reenviar`. Conserva su `(meter_id, timestamp)`, así que el destino absorbe las repeticiones.
4. Un rechazo no lo borra, porque puede ser pasajero. Tras `max_rechazos` pasa a `<diario>.rechazados`.

Hay un diario por `--target` y un candado impide que dos simuladores usen el mismo; dos productores simultáneos contra el mismo destino necesitan distinto `directorio_emisor`. El diario usa el nombre del destino, no la dirección: si cambia el `--endpoint`, lo pendiente se envía a la nueva. Los datagramas normales no se persisten. Si el disco falla, el crítico se envía igual y se avisa. La carpeta debe estar en disco, no en tmpfs.

## Métricas

| Archivo (en `resultados/`) | Contenido |
|---|---|
| `simulador-llamadas-<sello>.csv` | Una fila por llamada Ice: inicio, tamaño del lote, latencia de extremo a extremo y resultado |
| `simulador-resumen.csv` | Una fila por corrida: throughput, success rate, missing rate, críticos confirmados, percentiles p50, p95 y p99, tiempo de guardado en el emisor, reenviados y pendientes |

La latencia del ACK no incluye el guardado en el emisor, que se informa aparte, y los reenvíos de corridas anteriores no cuentan en las métricas de la corrida. Un crítico "perdido" en una corrida puede seguir pendiente en el diario y entregarse después.

Definiciones:

| Métrica | Fórmula |
|---|---|
| Throughput | (aceptados + duplicados) / segundos |
| Success rate | (aceptados + duplicados) / enviados |
| Missing rate | perdidos / enviados (sin ACK tras el timeout o tras agotar los reintentos) |
| Latencia | Envío → ACK de cada llamada exitosa, medida en el emisor |

## Estructura

```text
simulador-ami/
├── build.gradle
├── config/simulacion.yaml
└── src/main/java/co/edu/icesi/ami/simulador/
    ├── Simulador.java       Punto de entrada y reporte
    ├── config/              YAML
    ├── dispositivos/        DispositivoSimulado y CargadorTopologia
    ├── trafico/             GeneradorCarga (productores, ritmo, reintentos)
    ├── eventos/             SelectorEventos (probabilidades y forzados)
    ├── fiabilidad/          IPersistEmisor y PersistirDatagramasEmisor
    └── metricas/            MetricasSimulador
```
