# Rendimiento: qué se optimizó, cuánto se ganó y cómo repetirlo

Mediciones del 2026-11-27 en el portátil (AMD Ryzen 7 7730U, 8 núcleos y 16 hilos, 15 GB, NVMe), todo en la misma máquina y con poca memoria libre. **Son de referencia: las del informe salen de las PC de la U.** No se ha medido el dataset completo de 756 millones de filas ni ningún despliegue en varias máquinas.

> **Desde el 2026-11-29 el balance de la distribuida usa Master/Worker** (N4 reparte 12 tareas entre los Workers de N6, cada uno con su copia columnar). Las secciones 1 y 3 describen la versión anterior, con Fork/Join dentro de N4; sirven para explicar de dónde sale la mejora, pero sus tiempos hay que volver a medirlos con Master/Worker. El primer registro en la U está en la sección 6.

## 1. Balance anual (151.372.800 lecturas)

Todas las variantes producen el mismo balance; la validada contra la referencia da 192/192 (diferencia máxima 0,0018 %).

| Variante | Tiempo |
|---|---|
| Monolito: secuencial desde PostgreSQL | 113,9 s |
| Distribuida leyendo PostgreSQL, 1 hilo | 57,9 s |
| Distribuida leyendo PostgreSQL, Fork/Join (8 a 16 hilos) | 13,9 a 16,2 s |
| Columnar, 1 hilo, nodo en servicio | 0,22 s |
| Columnar, 2 hilos, nodo en servicio | 0,12 s |
| **Columnar, 8 hilos, nodo en servicio** | **0,06 s** (primera corrida tras arrancar: 0,18 a 0,2 s) |
| Columnar, comando `balance` (JVM recién arrancada) | 0,31 a 0,61 s; el comando completo con el arranque de Java, 0,75 a 0,85 s |
| Columnar con los archivos fuera de la caché del sistema, comando `balance` | 1,4 s (una medición, con precarga activada) |

Construir el almacén columnar cuesta **17 a 18 s una sola vez tras cada importación** y ocupa 1,3 GB. Si la medición del concurso incluye la preparación de los datos, hay que sumarlo.

La duración es la que registra `MotorPerdidas`: abrir la fuente, calcular y clasificar. No incluye guardar el resultado en el nodo 3. En el servicio el almacén ya está abierto y precargado.

### De dónde sale la mejora

Con un hilo, pasar de PostgreSQL a columnar baja de 57,9 s a 0,22 s: **la mayor parte es el formato de datos**, no el patrón. Se deja de transferir y convertir 151 millones de filas por JDBC; se recorren dos columnas contiguas mapeadas en memoria. El Fork/Join aporta después unas 3,6 veces más (0,22 a 0,06 s). Con PostgreSQL como fuente aportaba de 3,6 a 4 veces.

Conviene decirlo así en la sustentación. Atribuir toda la diferencia con el monolito al Fork/Join no se sostiene, y el monolito también mejoraría con un almacén columnar.

### Qué es y qué no es

- Cada corrida **recorre las 151 millones de lecturas** y calcula `MAX - MIN` por medidor y mes y las alarmas TAMPER. No hay agregados precalculados.
- PostgreSQL sigue siendo la fuente de verdad. La copia columnar es derivada y local a cada Worker (nodo 6).
- Cada importación cambia la versión del histórico. Si la copia no corresponde, la corrida lee de PostgreSQL y lo avisa (comprobado).
- Si el profesor exige que el análisis lea de la base de datos, usar `worker.fuente: remota` (`AMI_WORKER_FUENTE=remota`): cada Worker lee su mes del nodo 3 por `IDataReader`. Ese tiempo **todavía no se ha medido con Master/Worker**; con el Fork/Join leyendo PostgreSQL eran 14 a 16 s. **Conviene confirmarlo antes de la sustentación.**

## 2. Ingesta en tiempo real

Medida con la cola en disco real y el mismo simulador contra los dos sistemas.

| Medición | Monolito | Distribuida |
|---|---|---|
| ACK p50 / p99 a 2.000/s | 1.612 / 3.105 us | 449 / 887 us (*) |
| Máximo aceptado, un datagrama por llamada, 32 hilos | 2.769/s | 35.381/s (*) |
| Aceptado con lotes de 100, 16 hilos | 2.876/s | 278.000/s, 100 % aceptado |
| Guardado y procesado de forma sostenida | 2.876/s | 259.000/s |

(*) Medido ya con el diario preasignado y antes de subir `prefetch` y de añadir el worker de críticos; esos dos cambios son del lado del consumidor.

Tiempo desde que la cola recibe un datagrama hasta que queda guardado y procesado (distribuida, configuración final):

| Carga | Normales p50 / p99 | Críticos p50 / p99 |
|---|---|---|
| 100/s | 3 / 5 ms | 4 / 6 ms |
| 5.000/s | 2 / 5 ms | 2 / 9 ms |
| Crítico aislado, sistema en silencio (16 reportes de la terminal) | — | p50 18 ms, máximo 80 ms (antes 95 y 203 ms) |

El ACK de los dos sistemas no significa lo mismo: el monolito confirma tras el `COMMIT` en PostgreSQL; la distribuida, tras el `fsync` de la cola.

Una prueba del monolito a 500/s dio un resultado anómalo (p50 25 ms y solo 300/s) y no se usa. Repetirla en la U.

### Aviso sobre cifras anteriores

Las latencias de la distribuida publicadas antes del 2026-11-27 (p50 de 114 us) **no son válidas**: la cola estaba en `/tmp`, que en el portátil es memoria (tmpfs) y no paga el `fsync`. En la U, comprobar con `df -T` que `~/ami_miguel` esté en disco.

## 3. Cambios

| # | Cambio | Efecto |
|---|---|---|
| 1 | `AlmacenColumnar` (entonces en el nodo 4; hoy en cada Worker, nodo 6): un archivo por mes, energía y evento contiguos por medidor, mapeado en memoria | Balance de unos 14 s a 0,06 s |
| 2 | Fork/Join de grano fino: 1.728 tareas (mes, medidor) con `RecursiveAction` en vez de 12 bloques. **Eliminado el 2026-11-29** (commit `a1e3c3d`): lo reemplazó el Master/Worker | Reparto parejo entre hilos |
| 3 | Diario de la cola preasignado en tramos de 32 MB, con CRC32C por registro | `fsync` de 454 a 203 us (p50, prueba aislada) |
| 4 | `prefetch` de 50 a 2000, que es un máximo: con poca carga los lotes siguen siendo pequeños | Persistencia sostenida de 47.000 a unas 243.000/s |
| 5 | Un `IngestWorker` dedicado a `eventos-criticos` | Crítico aislado de 95 a 18 ms (p50) |

Fiabilidad tras el cambio 3, con `kill -9` al nodo 2 en plena carga:

| Carga | Confirmados | En la base | Confirmados perdidos | Críticos |
|---|---|---|---|---|
| 500/s | 6.011 | 6.011 | 0 | 31/31 |
| 20.000/s | 186.898 | 186.904 | 0 | 171/171 |
| 100.000/s, lotes de 100 | 968.508 | 968.508 | 0 | 643/643 |

Los 6 de más a 20.000/s son datagramas guardados cuyo ACK no llegó al emisor. `kill -9` prueba la caída del proceso, **no un corte de energía**. Los datagramas normales enviados mientras el nodo está abajo se pierden porque el simulador no los reintenta.

## 3b. Costo de la persistencia en el emisor

Distribuida, dos rondas con y sin `PersistirDatagramasEmisor`, 12 s cada una.

| Carga | Throughput y latencia del ACK | Tiempo añadido a cada crítico antes de enviarlo (p50) |
|---|---|---|
| 2.000/s | Sin diferencia fuera de la variación entre rondas (p50 425 a 474 us) | 0,88 a 0,91 ms |
| Máximo, un datagrama por llamada | Sin diferencia apreciable (33.600 a 35.200/s) | 0,65 ms |

La latencia del ACK no incluye ese tiempo. Las cifras de las secciones 2 y 3 se midieron antes de añadir este componente; el envío de los datagramas normales no cambió.

Recuperación, igual en el monolito y la distribuida: con `kill -9` al servidor y luego al simulador, el emisor tenía 53 críticos guardados, 16 sin ACK y sin estar en la base; `--reenviar` entregó los 16, quedaron 53 de 53 en la base y 53 alarmas.

## 4. Cómo repetirlo

```bash
cd src && gradle test shadowJar && cd arquitectura-distribuida
export AMI_HOME=$HOME/ami_miguel          # en disco, no en /tmp
scripts/importar.sh --origen <muestra anual> --reemplazar     # esperar a que termine
scripts/iniciar-todo.sh
JAR=$(ls $PWD/build/libs/*-all.jar); CFG=$PWD/config/arquitectura.yaml; cd $AMI_HOME
java -jar $JAR columnar --config $CFG                        # tras cada importación
java -jar $JAR cliente --config $CFG --usuario admin --clave admin123 --ejecutar-balance   # repetir 10 veces
java -jar $JAR validar --config $CFG --referencia <balance_mensual_referencia.csv>
```

Variables útiles: `AMI_WORKER_FUENTE=columnar|remota`, `AMI_WORKER_HILOS`, `AMI_ANALITICA_TRANSFORMADORES_POR_TAREA`, `AMI_INGESTA_PREFETCH`, `AMI_INGESTA_TRABAJADORES`. El número de Workers se cambia con las líneas de `analitica.trabajadores` y los procesos levantados (`scripts/nodo.sh worker iniciar <puerto>`). Reportar la primera corrida aparte de las siguientes.

## 5. Antes de competir

1. Preguntar qué se cronometra: el cálculo, el comando completo, o importación más cálculo; y si se admite una copia columnar derivada.
2. Medir en la U. Con menos núcleos, un disco más lento o poca memoria, las cifras cambian.
3. Probar en la U con 1, 2 y 4 Workers y distintos `AMI_WORKER_HILOS`. Con el Fork/Join anterior, en el portátil 8 hilos (núcleos físicos) fue algo mejor que 16: 0,060 frente a 0,070 s.
4. Si la memoria libre es menor que el almacén (1,3 GB en la muestra; unos 6,8 GB estimados para el dataset completo), el balance leerá de disco y será más lento.

## 6. Redespliegue en la U del 2026-11-29 (no comparable)

Mismo histórico (151.372.800 filas) en la `205m05`, las dos implementaciones con el código corregido y la base recién limpiada (ver `docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md`, sección 11). Las dos validan 192/192 contra la referencia, con 42 transformador-mes críticos y diferencia máxima de 0,0018 %.

| Medición | Valor | Condiciones |
|---|---|---|
| Monolito, balance secuencial | 330,4 s (458.196 filas/s) | Carga de 8 a 9; disco al 70 % de presión |
| Distribuida, construcción del almacén columnar | 93 s con 2 hilos | Carga de 9 a 15. Con 4 hilos falló al abrir la conexión del mes 6 |
| Distribuida, balance Master/Worker, 2 Workers, 12 tareas | 326 ms (corrida 1), 705 ms (corrida 2) y 695 ms (corrida 3) | Carga de 4 a 9; 0 reasignaciones; en la corrida 2, 7 y 5 tareas por Worker. La corrida 3 es la del jar final, sin el código del Fork/Join |

**Estas cifras no se usan en el informe.** Otro equipo tenía la máquina cargada (PostgreSQL en Docker con un `ANALYZE` largo) y el monolito siguió corriendo mientras se medía la distribuida. Como referencia, el mismo balance del monolito tardó de 175 a 185 s en las corridas del 27 y 28 de noviembre con la máquina tranquila. El resumen de la corrida 1 de la distribuida dice "4 Workers" por un error de conteo del Master corregido ese mismo día (ver `docs/CAMBIOS_AL_DEPLOYMENT.md`, punto 34): eran 2.

Para la comparación: `uptime` menor que 1 antes y después, una sola implementación arriba, 3 repeticiones o más, y reportar la primera corrida aparte.

Los resúmenes de esas corridas están en `~/ami_miguel/resultados/balance-distribuida.csv` (distribuida) y `~/ami_miguel/app/monolito-base/resultados/balance.csv` (monolito). Dos cuidados al usarlos:

- El CSV de la distribuida tenía la cabecera del formato anterior (15 columnas) y las corridas del 29 se escribieron con el nuevo (12 columnas: `...,criticos,workers,detalle`). Se dejó un archivo nuevo con la cabecera correcta y solo las corridas del 29; el original quedó en `respaldos/20261129/balance-distribuida-formato-viejo.csv`.
- Al limpiar la base, `id_corrida` volvió a empezar en 1 en las dos implementaciones: en el CSV del monolito hay identificadores repetidos entre el 28 y el 29. Distinguirlas por la columna `instante`.
