# Validación experimental: monolito base frente a arquitectura distribuida (2026-11-29)

> **Estado:** completo. Monolito: 33 de 33 corridas limpias. Distribuida: protocolo completo con corridas limpias del 28 y del 29 de noviembre (sección 2.1), y balance anual con Master/Worker medido el 29 (3 de 4 corridas limpias).

Responde al punto 6 de la Fase 4 del enunciado: someter a las dos implementaciones, en las mismas condiciones de hardware y red, a ráfagas concurrentes de datagramas en tiempo real y al procesamiento analítico del año histórico, y medir, graficar y analizar latencia, throughput, fiabilidad (*success rate* frente a *missing rate*) y tiempo y recursos del balance energético anual.

Es la segunda tanda en la sala 205. La primera, del 27 y 28 de noviembre, está en `../comparacion-20261128/`. Esta se hizo tras el redespliegue del 29 de noviembre con el código corregido: Master/Worker en la distribuida (sin Fork/Join) y la base de datos verificada, respaldada y limpiada antes de medir (`docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md`, sección 11).

## 1. Qué se comparó

| | Monolito base (control) | Arquitectura distribuida refinada |
|---|---|---|
| Procesos | 1 proceso Java, 1 hilo de servidor Ice | 7 procesos: IceStorm, N2 ingesta, N3 almacenamiento, N4 Master, 2 Workers (N6) y N5 aplicación |
| Recepción de datagramas | Síncrona: recibe, `INSERT` + `COMMIT` en PostgreSQL y responde el ACK en la misma llamada | Cola durable con diario en disco: ACK tras el `fsync`; los `IngestWorker` consumen y persisten aparte (Asynchronous Queuing, Reliable Messaging, Competing Consumers) |
| Notificación de estado | Consola web con *polling* | Observer sobre IceStorm y callback al dashboard |
| Balance anual | Secuencial, lee las 151.372.800 filas de PostgreSQL | Master/Worker: 12 tareas (un mes cada una) repartidas entre 2 Workers, cada uno con su copia columnar del histórico |
| Puerto de ingesta | Ice TCP 9000 | Ice TCP 10100 |

El simulador, el contrato R12, la muestra de datos y el criterio del balance (`MAX − MIN` de energía por medidor y mes, umbral del 8 %) son los mismos para las dos.

## 2. Condiciones del experimento

| Elemento | Valor |
|---|---|
| Máquina | `205m05` (sala 205), 8 núcleos, 31 GB de RAM, disco mecánico de 7.200 rpm |
| Variante | Todo en **1 PC**: servidor, base de datos y simulador por `localhost`. La variante en 4 PC no se repitió porque requiere las otras máquinas de la sala |
| Software | Java 21 (Temurin), PostgreSQL 16 (clúster propio en el puerto 5440), ZeroC Ice 3.7.10 e IceStorm |
| Datos | Muestra anual de 16 transformadores, 144 identificadores (128 medidores y 16 macromedidores) y **151.372.800 lecturas** de 2025 |
| Simulador | `simulador-ami` con la topología de esa muestra; la misma versión para los dos destinos |
| Base de datos | Verificada sin conexiones ajenas, bloqueada, respaldada y limpiada antes de la tanda (tiempo real y alarmas en 0) |
| Aislamiento | **Una implementación a la vez**: la otra se detuvo durante toda la medición |
| Fechas | Monolito: 2026-11-29, 14:38 a 15:36. Distribuida, tiempo real: 2026-11-28 (protocolo completo, 08:44 a 09:32, y fallos de 11:35) más las corridas limpias del 29 (desde las 15:36). Distribuida, balance: 2026-11-29, 20:28 a 20:32 |

### 2.1 Por qué la distribuida combina el 28 y el 29

El 29 la máquina estuvo saturada por otros equipos desde las 16:00 (carga de hasta 33 en 8 núcleos, más de 20 usuarios) y el protocolo, que solo mide con la máquina tranquila, alcanzó a hacer 10 corridas limpias de la distribuida. Para completar la comparación sin relajar ese criterio se usaron las corridas limpias del 28 de noviembre, que cumplen las mismas condiciones:

| Condición | Comprobación |
|---|---|
| Mismo código de ingesta | `ingesta`, `mensajeria`, `aplicacion`, `persistencia`, `dominio` y `util` no cambian entre el commit desplegado el 28 (`2ca9df5`) y `b16449f`. Lo que cambió el 29 es el balance (Master/Worker) |
| Mismo simulador | De los 816 archivos del jar del 28 y del 29 solo difieren `Ack.class` y `Datagrama.class`, que genera `slice2java` al compilar; `AMI.ice` no cambia desde el 16 de noviembre |
| Misma máquina, guion y criterio | `205m05`, `correr-experimento.sh`, carga menor que 1,5 al empezar y menor que 3 al terminar |
| Reproducible entre días | El monolito medido el 28 y el 29 da lo mismo (tabla de la sección 4.4) |

Del 28 se descartó el **balance** de la distribuida, porque se hizo con el Fork/Join eliminado el 29: se analizó una copia de la carpeta sin esas filas (`20261128-084428-distribuida-1pc-sin-balance`). El balance de la distribuida se mide de nuevo con Master/Worker.

## 3. Protocolo de pruebas

Guion: `src/simulador-ami/scripts/correr-experimento.sh`, igual para las dos implementaciones; solo cambian el endpoint y los comandos de control. Orquestación de esta tanda: `~/ami_miguel/tmp/orquestar-20261129.sh` y, para repetir lo que no salga limpio, `completar-20261129.sh`.

| Escenario | Parámetro | Duración | Repeticiones | Qué mide |
|---|---|---|---|---|
| Nominal | 144 dispositivos a su ritmo normal | 60 s | 3 | Operación ordinaria |
| Ráfaga | 100, 500, 1.000 y 5.000 datagramas/s pedidos | 60 s | 3 por tasa | Throughput y latencia ante picos |
| Concurrencia | Ráfaga de 5.000/s con 8, 32 y 64 hilos del simulador | 60 s | 3 por nivel | Cuánta concurrencia aprovecha cada arquitectura |
| Críticos | Ráfaga de 500/s con 50 LAST_GASP y 50 TAMPER forzados | 60 s | 3 | Entrega de eventos críticos |
| Fallo inducido | Ráfaga de 500/s y 20 LAST_GASP; el servidor se detiene a los 20 s y vuelve a los 10 s | 60 s | 3 | Fiabilidad ante caída (monolito completo; distribuida: nodo 2 de ingesta) |
| Balance anual | Año 2025 completo | Lo que tarde | 3 | Tiempo total y recursos del análisis R7 |

### Métricas

| Métrica | Definición |
|---|---|
| Throughput (dps) | Datagramas aceptados (con ACK) por segundo de corrida |
| Latencia p50, p95 y p99 | Tiempo desde que el simulador envía hasta que recibe el ACK, por llamada |
| Success rate | Aceptados / enviados |
| Missing rate | 1 − success rate: perdidos, rechazados o sin ACK |
| Críticos confirmados | Eventos críticos forzados con ACK, sobre los enviados |
| Duración del balance | Reloj de pared del comando completo, medido por el guion |
| CPU y memoria | `vmstat` cada segundo durante la corrida |

### Control de condiciones

- Cada corrida empieza solo si la carga de 1 minuto es menor que **1,5**; si no, el guion espera hasta 3 horas.
- Si al terminar la carga es de **3 o más** (otro usuario empezó a trabajar), la corrida queda marcada `carga_alta_durante` y el análisis la excluye.
- En el fallo inducido se comprueba que el corte cayó dentro de la corrida y que el servidor volvió a arrancar; si no, la corrida se excluye.
- Las corridas excluidas se repiten hasta tener **3 repeticiones limpias** por escenario (`faltantes-experimento.sh`).
- Se reportan media ± desviación estándar de las repeticiones limpias.

## 4. Resultados: datagramas en tiempo real

### 4.1 Monolito (33 de 33 corridas limpias)

| Escenario | Parámetro | Tasa pedida | Throughput (dps) | Success rate | Missing rate | p50 (ms) | p95 (ms) | p99 (ms) | Críticos confirmados |
|---|---|---|---|---|---|---|---|---|---|
| Nominal | 144 dispositivos | 144 | 89,7 ± 19,0 | 1,0000 | 0,0000 | 66,8 | 168,1 | 418,2 | 5 de 5 |
| Ráfaga | 100/s | 100 | 94,7 ± 1,1 | 1,0000 | 0,0000 | 57,5 | 123,4 | 222,8 | 5 de 5 |
| Ráfaga | 500/s | 500 | 101,7 ± 2,3 | 1,0000 | 0,0000 | 66,7 | 122,2 | 221,5 | 6 de 6 |
| Ráfaga | 1.000/s | 1.000 | 102,1 ± 1,5 | 1,0000 | 0,0000 | 66,7 | 117,0 | 210,9 | 6 de 6 |
| Ráfaga | 5.000/s | 5.000 | 103,3 ± 0,8 | 1,0000 | 0,0000 | 66,7 | 122,1 | 199,3 | 6 de 6 |
| Concurrencia | 8 hilos | 5.000 | 101,4 ± 2,4 | 1,0000 | 0,0000 | 66,7 | 125,0 | 203,4 | 6 de 6 |
| Concurrencia | 32 hilos | 5.000 | 100,1 ± 6,9 | 0,9989 | 0,0011 | 272,8 | 455,5 | 852,8 | 18 de 18 |
| Concurrencia | 64 hilos | 5.000 | 99,0 ± 1,2 | 0,9921 | 0,0079 | 569,8 | 901,8 | 1.460,6 | 12 de 12 |
| Críticos | 500/s | 500 | 93,1 ± 1,3 | 1,0000 | 0,0000 | 66,7 | 144,7 | 260,9 | **312 de 312** |
| Fallo inducido | 500/s, corte de 10 s | 500 | 80,4 ± 2,1 | **0,5739** | **0,4261** | 66,7 | 119,5 | 273,9 | **60 de 71** |

### 4.2 Distribuida en 1 PC

Corridas limpias del 28 y del 29 (n por fila). Se excluyeron 5: cuatro del 29 con carga alta durante la corrida (tres de ingesta y un balance) y un fallo del 28 cuyo corte cayó fuera de la corrida (`excluidas.csv`).

| Escenario | Parámetro | n | Tasa pedida | Throughput (dps) | Success rate | Missing rate | p50 (ms) | p95 (ms) | p99 (ms) | Críticos confirmados |
|---|---|---|---|---|---|---|---|---|---|---|
| Nominal | 144 dispositivos | 5 | 144 | 127,1 ± 11,1 | 1,0000 | 0,0000 | 56,7 | 93,9 | 158,3 | 10 de 10 |
| Ráfaga | 100/s | 7 | 100 | 97,3 ± 1,9 | 1,0000 | 0,0000 | 56,3 | 105,1 | 196,6 | 14 de 14 |
| Ráfaga | 500/s | 6 | 500 | 124,5 ± 13,8 | 1,0000 | 0,0000 | 58,6 | 100,1 | 171,1 | 12 de 12 |
| Ráfaga | 1.000/s | 5 | 1.000 | 131,1 ± 43,3 | 1,0000 | 0,0000 | 57,0 | 143,3 | 257,8 | 9 de 9 |
| Ráfaga | 5.000/s | 3 | 5.000 | 180,0 ± 0,7 | 1,0000 | 0,0000 | 39,9 | 78,7 | 132,4 | 9 de 9 |
| Concurrencia | 8 hilos | 3 | 5.000 | 167,8 ± 9,9 | 1,0000 | 0,0000 | 43,7 | 87,4 | 129,0 | 7 de 7 |
| Concurrencia | 32 hilos | 3 | 5.000 | 618,9 ± 71,1 | 1,0000 | 0,0000 | 47,0 | 92,3 | 150,1 | 82 de 82 |
| Concurrencia | 64 hilos | 3 | 5.000 | 643,3 ± 41,4 | 1,0000 | 0,0000 | 94,3 | 156,8 | 257,4 | 62 de 62 |
| Críticos | 500/s | 3 | 500 | 155,2 ± 1,7 | 1,0000 | 0,0000 | 41,4 | 99,8 | 155,0 | **320 de 320** |
| Fallo inducido | 500/s, corte de 10 s | 5 | 500 | 105,4 ± 25,6 | **0,6006** | **0,3994** | 53,3 | 116,2 | 181,9 | **90 de 117** |

### 4.3 Comparación

| Medida | Monolito | Distribuida | Relación |
|---|---|---|---|
| Throughput con 8 emisores (5.000/s pedidos) | 101 dps | 168 dps | 1,7 veces |
| Throughput con 32 emisores | 100 dps | 619 dps | **6,2 veces** |
| Throughput con 64 emisores | 99 dps | 643 dps | **6,5 veces** |
| Latencia p95 con 64 emisores | 902 ms | 157 ms | **5,7 veces menor** |
| Latencia p99 con 64 emisores | 1.461 ms | 257 ms | 5,7 veces menor |
| Missing rate con 64 emisores | 0,0079 | 0,0000 | Sin pérdidas |
| Críticos confirmados (ráfaga de 500/s) | 312 de 312 | 320 de 320 | Las dos entregan el 100 % |
| Fallo inducido de 10 s: missing rate | 0,426 | 0,399 | Similar |
| Fallo inducido: críticos confirmados en la corrida | 60 de 71 (85 %) | 90 de 117 (77 %) | Ver conclusión 4 |
| Fallo inducido: confirmados por segundo tras el arranque | Vuelve a unos 100 | Sube a 200–250 | La distribuida recupera el atraso |

![Throughput según la tasa pedida](throughput-vs-tasa.png)

![Latencia según la tasa pedida](latencia-vs-tasa.png)

![Concurrencia: throughput y latencia p95 con 8, 32 y 64 emisores](concurrencia.png)

![Fallo inducido: confirmados por segundo durante el corte](fallo-inducido.png)

### 4.4 Reproducibilidad entre días (monolito)

| Medida | 28 de noviembre | 29 de noviembre |
|---|---|---|
| Balance anual | 181,1 ± 3,7 s | 187,8 ± 4,0 s (3,7 % más) |
| Fallo inducido: missing rate | 0,448 ± 0,040 | 0,426 ± 0,017 |
| Fallo inducido: p50 de latencia | 66,7 ms | 66,7 ms |
| Fallo inducido: críticos confirmados | 59 de 69 | 60 de 71 |

La misma implementación, en la misma máquina y con el mismo criterio, da cifras dentro de la variación normal entre corridas.

## 5. Resultados: análisis del año de datos (R7)

### 5.1 Tiempo y recursos

| Implementación | n | Duración (s) | Mediana (s) | Mín – máx (s) | Filas por segundo | CPU promedio | CPU pico |
|---|---|---|---|---|---|---|---|
| Monolito | 3 | **187,8 ± 4,0** | 186,2 | 184,9 – 192,3 | 806.191 | 15,2 % | 30,0 % |
| Distribuida (Master/Worker, 2 Workers) | 3 | **0,9 ± 0,1** | 0,9 | 0,8 – 1,0 | 174.396.209 | — (*) | — (*) |

El 15 % de CPU promedio en una máquina de 8 núcleos equivale a poco más de **un núcleo**: el monolito recorre el año con un solo hilo y espera al disco.

![Balance anual: monolito frente a distribuida (escala logarítmica)](balance-anual.png)

(*) `vmstat` muestrea cada segundo y la corrida de la distribuida dura menos de uno: no alcanza a registrar CPU.

Detalle de la distribuida (tiempo del comando completo, que incluye arrancar la JVM del cliente, y tiempo de cálculo que informa el Master):

| Corrida | Comando | Cálculo en el Master | Estado |
|---|---|---|---|
| r1 (20:28) | 17,9 s | 14,7 s | Excluida: carga alta durante la corrida y caché fría (ver abajo) |
| r2 (20:29) | 0,87 s | 0,27 s | Limpia |
| r3 (20:30) | 0,78 s | 0,21 s | Limpia |
| r1 de reposición (20:32) | 0,98 s | 0,41 s | Limpia |

**Caché fría.** La corrida excluida tardó 17,9 s porque, tras cinco horas de lectura intensa de disco por otros equipos, el sistema operativo había desalojado de memoria el almacén columnar de los Workers: la primera tarea de un Worker tardó 9,2 s en lugar de 0,12 s. Con el almacén ya en memoria, las corridas siguientes bajan a menos de 1 s. No entra en las cifras, pero muestra que el tiempo de la distribuida depende de que la copia columnar quepa y permanezca en memoria.

### 5.2 Balance energético anual obtenido

Las dos implementaciones producen **el mismo resultado, cifra por cifra** (última corrida de cada una en `ami_monolito` y `ami_series`), y las dos validan **192 de 192** balances transformador-mes contra `balance_mensual_referencia.csv`, con diferencia máxima de 0,0018 % (tolerancia de 0,01 %).

| Magnitud (16 transformadores, 2025) | Valor |
|---|---|
| Energía inyectada (macromedidores) | 4.854.473 kWh |
| Energía registrada (medidores de clientes) | 4.512.511 kWh |
| Pérdidas | 341.962 kWh (**7,04 %**) |
| Balances transformador-mes | 192: **42 críticos** y 150 normales |
| Balances circuito-mes | 48: 35 críticos |

Pérdidas por transformador (umbral de criticidad: 8 %):

| Transformador | Circuito | Meses críticos | % mínimo | % promedio | % máximo | Pérdidas anuales (kWh) |
|---|---|---|---|---|---|---|
| T-412 | MT-04 | 11 | 3,16 | 17,67 | 19,22 | 50.622 |
| T-102 | MT-01 | 10 | 3,11 | 18,87 | 22,27 | 59.217 |
| T-308 | MT-03 | 9 | 3,20 | 15,42 | 19,69 | 48.656 |
| T-115 | MT-01 | 7 | 3,18 | 15,88 | 25,24 | 46.078 |
| T-205 | MT-02 | 5 | 3,47 | 9,03 | 16,97 | 31.775 |
| Los otros 11 | todos | 0 | 3,01 | entre 3,01 y 3,64 | 3,64 | entre 8.361 y 10.944 |

Meses críticos por transformador:

| Mes | Transformadores críticos (% de pérdidas) |
|---|---|
| Enero | Ninguno |
| Febrero | T-412 (19,0) |
| Marzo | T-102 (22,2), T-412 (19,2) |
| Abril | T-102 (21,9), T-308 (19,4), T-412 (18,9) |
| Mayo | T-102 (22,0), T-308 (19,5), T-412 (19,0) |
| Junio | T-102 (22,1), T-115 (25,0), T-308 (19,6), T-412 (19,1) |
| Julio | T-102 (21,9), T-115 (24,8), T-308 (19,4), T-412 (18,8) |
| Agosto a diciembre | T-102, T-115, T-205, T-308 y T-412 (entre 16,7 y 25,2) |

Por circuito (agregado de sus 4 transformadores; un circuito-mes es crítico si tiene al menos un transformador crítico):

| Circuito | Meses críticos | % agregado mínimo | % promedio | % máximo |
|---|---|---|---|---|
| MT-01 | 10 | 3,09 | 10,34 | 13,52 |
| MT-02 | 5 | 3,28 | 4,81 | 6,98 |
| MT-03 | 9 | 3,22 | 6,28 | 7,36 |
| MT-04 | 11 | 3,23 | 6,91 | 7,31 |

Lectura: los valores se agrupan en dos bandas, de 3,0 a 3,6 % (pérdidas técnicas) y de 16,7 a 25,2 % (pérdidas no técnicas), sin meses intermedios. Por eso el umbral del 8 % separa los casos sin ambigüedad. Las pérdidas se instalan en un transformador y no desaparecen: una vez que un transformador entra en la banda alta, sigue ahí el resto del año. MT-01 es el circuito más afectado, porque tiene dos transformadores críticos (T-102 y T-115) desde junio.

## 6. Conclusiones técnicas

1. **El monolito tiene un techo de unos 100 datagramas por segundo, sin importar la demanda.** Con ráfagas de 100 a 5.000/s el throughput queda entre 95 y 103 dps. Un solo hilo de Ice atiende cada llamada hasta el `COMMIT` en PostgreSQL. Con un disco de 7.200 rpm cada `COMMIT` cuesta unos 8 a 9 ms, así que el máximo teórico ronda 1 / 8,5 ms ≈ 118 dps.
2. **En el monolito, más concurrencia solo agrega espera.** Con 8, 32 y 64 hilos del simulador el throughput no cambia (101, 100 y 99 dps), pero la mediana de la latencia crece casi proporcionalmente: 67, 273 y 570 ms, unos 8,5 a 8,9 ms por cada emisor en cola. A 64 hilos el p99 pasa de 1,4 s y empiezan a perderse datagramas por plazo vencido (missing rate de 0,8 %).
3. **El monolito pierde datos ante una caída.** Con un corte de 10 s en una ráfaga de 500/s, el missing rate es de **0,43** y se pierden 11 de 71 eventos críticos (85 % confirmados). Sin cola intermedia, lo que llega mientras el servidor está abajo no tiene dónde quedar.
4. **Ante la caída del punto de entrada, las dos pierden lo que llega mientras están abajo.** En el fallo inducido se detiene el proceso que recibe: el monolito completo o el nodo 2 de la distribuida. Durante el corte nadie confirma, el simulador no reintenta los datagramas normales y por eso el missing rate es similar (0,43 frente a 0,40). Los críticos que quedan sin confirmar en la distribuida no se pierden: el emisor los guarda en disco (`PersistirDatagramasEmisor`) y los reenvía con `--reenviar`, recuperación ya comprobada (`docs/RENDIMIENTO.md`, sección 3b). La garantía de la distribuida es otra: **lo que confirmó nunca se pierde**, porque el ACK sale después del `fsync` de la cola, y tras el arranque recupera el atraso al doble de velocidad que el monolito. Para que una caída no interrumpa la recepción hace falta replicar el nodo 2, que en este despliegue de 1 PC no se hizo.
5. **El análisis anual del monolito usa un solo núcleo:** 187,8 ± 4,0 s para 151 millones de lecturas (806.000 filas/s) con 15 % de CPU. Está limitado por la lectura secuencial desde PostgreSQL.
6. **Las dos implementaciones calculan exactamente el mismo balance** y validan 192/192. La diferencia entre ellas es de rendimiento y fiabilidad, no de resultado, lo que hace válida la comparación.
7. **La distribuida escala con la concurrencia y el monolito no.** Con 32 y 64 emisores simultáneos la distribuida confirma 619 y 643 datagramas por segundo, 6,2 y 6,5 veces más que el monolito, con un p95 de 92 y 157 ms frente a 456 y 902 ms. La diferencia la explican la cola durable (el ACK no espera a PostgreSQL), la confirmación en grupo (un `fsync` atiende a varios mensajes en espera) y los `IngestWorker` que persisten en paralelo. Es el driver de escalabilidad y rendimiento resuelto por Asynchronous Queuing, Reliable Messaging y Competing Consumers.
8. **Con pocos emisores la ventaja es menor.** Con 8 emisores la distribuida confirma 168 dps frente a 101 (1,7 veces): cada hilo del simulador espera su ACK antes de enviar el siguiente, así que con poca concurrencia las dos quedan limitadas por la ida y vuelta, no por el servidor.
9. **En operación normal las dos son fiables:** success rate de 1,0 en todas las ráfagas y el 100 % de los críticos confirmados (312 de 312 y 320 de 320). El monolito solo empieza a perder (0,8 %) con 64 emisores, por plazos vencidos.
10. **El balance anual pasa de 187,8 s a 0,9 s (unas 209 veces menos), con el mismo resultado.** La mayor parte de la mejora viene del **formato de datos**, no del patrón: cada Worker recorre una copia columnar del histórico mapeada en memoria en lugar de transferir 151 millones de filas por JDBC. En el portátil, con un solo hilo, ese cambio llevó el balance de 57,9 s a 0,22 s (`docs/RENDIMIENTO.md`). El Master/Worker aporta el reparto de las 12 tareas mensuales entre procesos (0 reasignaciones en las corridas limpias) y la tolerancia a un Worker caído, más que velocidad en este volumen. Conviene presentarlo así en la sustentación: el monolito también mejoraría con un almacén columnar, y la copia se construye una vez tras cada importación (93 s en la `205m05`).
11. **Síntesis frente a los drivers.** La distribuida cumple mejor el driver de **escalabilidad y rendimiento** (6,5 veces más throughput con 64 emisores, 209 veces menos tiempo de análisis) y el de **fiabilidad** en lo que confirma (lo confirmado no se pierde y el atraso se recupera al doble de velocidad). Las dos tienen la misma **corrección** (192/192). El costo es la complejidad: 7 procesos frente a 1, un almacén derivado que hay que reconstruir tras cada carga y más puntos de fallo que operar.

## 7. Limitaciones

- Una sola máquina compartida. Otros equipos la usaron durante toda la tarde (carga de hasta 33 en 8 núcleos); el protocolo esperó y excluyó, pero las condiciones no son las de un laboratorio aislado.
- La distribuida se midió en tiempo real el 28 de noviembre y el monolito el 29 (sección 2.1). Se compensó con la comprobación de código, simulador y reproducibilidad, pero no es una medición simultánea.
- Simulador, servidor y base en la misma PC: la red es `localhost` y no se mide el efecto de ZeroTier ni de una LAN.
- El disco mecánico domina el costo de cada `COMMIT` y `fsync`: con un SSD las cifras absolutas cambian, aunque el orden de las implementaciones debería mantenerse.
- El tiempo de la distribuida depende de tener el almacén columnar en memoria (1,3 GB): con la caché fría una corrida tardó 17,9 s (sección 5.1).
- La muestra es de 16 transformadores (151 millones de lecturas), no los 80 del dataset completo (757 millones).

## 8. Rastreo de las cifras

| Cifra | Fuente |
|---|---|
| Corridas, estados y exclusiones | `~/ami_miguel/experimentos/`: `20261129-143831-monolith`, `20261128-084428-distribuida-1pc` (analizada sin el balance), `20261128-113500-distribuida-1pc`, `20261129-153614-distribuida-1pc`, `20261129-201152-distribuida-1pc` y `20261129-203113-distribuida-1pc` (balance), `20261129-203012-distribuida-1pc` (una ráfaga adicional) y, para la reproducibilidad, `20261128-083108-monolith`. Copias en `data/raw/experimentos/`, no versionadas |
| Tablas de ingesta y balance | `resumen-ingesta.csv`, `resumen-balance.csv` y `corridas-detalle.csv` de esta carpeta (generados por `analizar_experimentos.py`) |
| Balance energético | Tablas `balance_mensual` y `balance_circuito` de `ami_monolito` (corrida 4) y `ami_series` (última corrida) |
| Validación 192/192 | `resultados/validacion-corrida-*.csv` del monolito y `resultados/validacion-distribuida-corrida-*.csv` |
