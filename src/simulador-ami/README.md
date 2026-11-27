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

Durante la ejecución se imprime un resumen cada `intervalo_reporte_s` con enviados, confirmados, rechazados, perdidos, reintentos y críticos confirmados.

## Métricas

| Archivo (en `resultados/`) | Contenido |
|---|---|
| `simulador-llamadas-<sello>.csv` | Una fila por llamada Ice: inicio, tamaño del lote, latencia de extremo a extremo y resultado |
| `simulador-resumen.csv` | Una fila por corrida: throughput, success rate, missing rate, críticos confirmados y percentiles p50, p95 y p99 |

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
    └── metricas/            MetricasSimulador
```
