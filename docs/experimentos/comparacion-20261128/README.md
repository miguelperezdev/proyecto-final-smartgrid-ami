# Despliegues AMI en la sala 205

Mediciones del 27 y 28 de noviembre de 2026. Muestra qué corrió en cada computador de la sala 205 y qué resultó al medir el monolito y la arquitectura distribuida. Las tres variantes usaron el mismo simulador, la misma muestra anual de 16 transformadores (151.372.800 lecturas) y el mismo guion de experimentos (`src/simulador-ami/scripts/correr-experimento.sh`).

| Variante | Dónde corrió |
|---|---|
| Monolito | 1 PC (205m05) |
| Distribuida en 1 PC | 1 PC (205m05) |
| Distribuida en 4 PC | 205m02, 205m03, 205m04 y 205m05 |

## El resultado en una tabla

| Medida | Monolito | Distribuida 1 PC | Distribuida 4 PC |
|---|---|---|---|
| Throughput con 8 hilos del simulador (ráfaga de 5.000/s pedidos) | 104 dps | 168 dps | 207 dps |
| Throughput con 32 hilos | 104 dps (no sube: 1 hilo de Ice) | 619 dps (3,7 veces más que con 8) | 752 dps (3,6 veces más que con 8) |
| Latencia p95 con 64 hilos | 823 ms | 157 ms | 109 ms |
| Críticos forzados confirmados (ráfaga de 500/s) | 309 de 309 | 320 de 320 | 318 de 318 |
| Fallo inducido de 10 s: missing rate | 0,448 (59 de 69 críticos) | 0,399 (90 de 117 críticos) | 0,328 (86 de 100 críticos) |
| Balance anual de 151.372.800 lecturas (mediana) | 179,3 s (un hilo, lee PostgreSQL) | 0,9 s (Fork/Join, almacén columnar) | 2,3 s (misma máquina; ver salvedades) |

Con pocos emisores simultáneos las tres variantes quedan cerca, porque cada hilo del simulador espera su ACK antes de mandar el siguiente. La diferencia aparece al subir la concurrencia. El monolito se queda en unos 105 datagramas por segundo y solo le crece la latencia. La distribuida aprovecha los mensajes en vuelo y confirma varios en grupo.

## Qué corrió en cada computador

En los diagramas, las flechas sólidas son el camino de un datagrama, las discontinuas su confirmación y las punteadas el trabajo que ocurre aparte.

### Monolito

```mermaid
flowchart LR
  subgraph M05["205m05 · 192.168.7.65 · 8 núcleos · 31 GB · disco de 7.200 rpm"]
    SIM["Simulador<br/>8 a 64 hilos<br/>144 dispositivos"]
    MONO["Monolito<br/>1 proceso · 1 hilo de Ice<br/>Ice :9000 · consola :8080"]
    PG[("PostgreSQL 16<br/>:5440")]
    SIM -- "datagrama" --> MONO
    MONO -- "INSERT + COMMIT" --> PG
    PG -. "≈ 8,5 ms por COMMIT" .-> MONO
    MONO -. "ACK tras COMMIT" .-> SIM
  end
```

Un solo proceso en la 205m05 recibe por Ice en el puerto 9000, guarda en PostgreSQL y responde el ACK después del `COMMIT`, todo en la misma llamada. El simulador corrió en la misma PC, así que todo va por `localhost`.

### Distribuida en 1 PC

```mermaid
flowchart LR
  subgraph M05["205m05 · 192.168.7.65 · todo en una PC, por localhost"]
    SIM["Simulador · nodo 1<br/>8 a 64 hilos<br/>diario de críticos"]
    N2["Nodo 2 · Ingesta<br/>cola durable con fsync<br/>Ice :10100"]
    IS["IceStorm :10101"]
    N5["Nodo 5 · Aplicación<br/>gateway SSL :10443<br/>Observer :10400"]
    N3["Nodo 3 · Almacenamiento<br/>:10200"]
    PG[("PostgreSQL 16<br/>:5440 · 11 GB")]
    N4["Nodo 4 · Analítica anual<br/>:10300 · Fork/Join"]
    COL[("Almacén columnar<br/>1,3 GB")]
    SIM -- "datagrama" --> N2
    N2 -. "ACK tras fsync" .-> SIM
    N2 -- "lotes" --> N3
    N3 -- "JDBC" --> PG
    N2 -- "avisos de estado" --> IS
    IS --> N5
    N5 -. "resincroniza c/30 s" .-> N3
    PG -. "se deriva (78 s, una vez)" .-> COL
    N4 -- "lee" --> COL
  end
```

Los cinco nodos, IceStorm, PostgreSQL y el simulador comparten la 205m05. El nodo 2 responde el ACK cuando el datagrama queda en su cola en disco. Guardarlo en PostgreSQL y avisar a la consola ocurre después.

### Distribuida en 4 PC

```mermaid
flowchart LR
  subgraph M04["205m04 · 192.168.7.64"]
    SIM["Simulador · nodo 1<br/>8 a 64 hilos<br/>diario de críticos"]
  end
  subgraph M02["205m02 · 192.168.7.62"]
    N2["Nodo 2 · Ingesta<br/>cola durable con fsync<br/>Ice :10100"]
    IS["IceStorm :10101"]
  end
  subgraph M03["205m03 · 192.168.7.63"]
    N5["Nodo 5 · Aplicación<br/>gateway SSL :10443<br/>Observer :10400"]
  end
  subgraph M05["205m05 · 192.168.7.65 · los datos no se movieron"]
    N3["Nodo 3 · Almacenamiento<br/>:10200"]
    PG[("PostgreSQL 16<br/>:5440 · 11 GB")]
    N4["Nodo 4 · Analítica anual<br/>:10300 · Fork/Join"]
    COL[("Almacén columnar<br/>1,3 GB")]
  end
  SIM -- "datagrama" --> N2
  N2 -. "ACK tras fsync" .-> SIM
  N2 -- "lotes" --> N3
  N3 -- "JDBC" --> PG
  N2 -- "avisos de estado" --> IS
  IS --> N5
  N5 -. "resincroniza c/30 s" .-> N3
  PG -. "se deriva (78 s, una vez)" .-> COL
  N4 -- "lee" --> COL
```

Son los mismos procesos, repartidos en la red local de la sala (192.168.7.x). Las máquinas se comunican por esa red, no por ZeroTier. El simulador ya no compite con el nodo 2, y el nodo 2 ya no comparte disco con PostgreSQL. Los nodos 3 y 4 se quedaron en la 205m05 con los datos, así que el balance anual se midió en la misma máquina que en la variante de 1 PC.

| PC | IP | Qué corrió |
|---|---|---|
| 205m04 | 192.168.7.64 | Simulador (nodo 1, los emisores) |
| 205m02 | 192.168.7.62 | Nodo 2 (ingesta y cola durable) e IceStorm |
| 205m03 | 192.168.7.63 | Nodo 5 (gateway SSL y Observer de la consola) |
| 205m05 | 192.168.7.65 | Nodos 3 y 4 (almacenamiento y analítica anual) con PostgreSQL |

### Qué pasa antes del ACK

| Paso | Monolito | Distribuida |
|---|---|---|
| 1 | Valida que el medidor y el transformador existen | Valida el datagrama en el nodo 2 |
| 2 | Abre una transacción: inserta la lectura, la alarma si es crítica y actualiza el estado del transformador | Lo escribe en el diario de la cola durable |
| 3 | Hace `COMMIT` y espera al disco | Un solo fsync confirma a todos los que esperan en ese momento |
| 4 | Responde `Aceptado`, `Duplicado` o `Rechazado` | Responde el ACK. Después, los `IngestWorker` lo guardan en el nodo 3 y se publica el aviso en IceStorm |
| Resultado | Un hilo de Ice: un datagrama a la vez | Confirmación en grupo: muchos datagramas por fsync |

## Ingesta en tiempo real

![Throughput y latencia p95 según los hilos del simulador](concurrencia.png)

**Más emisores simultáneos.** Con 32 hilos la distribuida casi cuadruplica su throughput y el monolito no se mueve. Se queda en el mismo techo de unos 105 dps y la espera se convierte en latencia: p95 de 428 ms con 32 hilos y de 823 ms con 64.

![Throughput real frente a la tasa pedida](throughput-vs-tasa.png)

**Throughput según la tasa pedida, con 8 hilos.** Ninguna variante alcanza los 500 dps pedidos con 8 emisores. El monolito se queda en unos 105; la distribuida llega a unos 180 en 1 PC y a unos 205 en 4 PC.

![Latencia según la tasa pedida](latencia-vs-tasa.png)

**Latencia según la tasa pedida.** El monolito marca 66,7 ms de p50 en casi todos los escenarios. Son 8 hilos en cola por 8,33 ms, lo que tarda una vuelta del disco de 7.200 rpm. La distribuida en 4 PC queda en 37,4 ms en las ráfagas.

## Fallo inducido

![Datagramas confirmados por segundo durante el fallo inducido](fallo-inducido.png)

**Ráfaga de 500/s con el destino detenido unos 10 s.** El área gris va desde que se detiene el proceso hasta que el script confirma que volvió a arrancar: 11, 13 y 15 s en la primera repetición. Durante el corte ninguna variante confirma nada. Lo que no alcanza a reintentarse se cuenta como missing. Los datagramas normales no se reintentan; los críticos se reintentan 5 veces, con espera de hasta 5 s.

En las tres variantes se pierden críticos, porque el corte dura más que los reintentos del emisor. Lo que sí cambia es la recuperación: en la distribuida, todo lo confirmado antes del corte ya estaba en la cola en disco y se procesa al volver.

## Balance anual

![Duración del balance anual en escala log](balance-anual.png)

| Implementación | n | Mediana (s) | Mín – máx (s) | Media ± desv. (s) | CPU prom. (%) |
|---|---|---|---|---|---|
| Monolito | 3 | 179,3 | 178,7 – 185,3 | 181,1 ± 3,7 | 14,8 ± 0,3 |
| Distribuida (1 PC) | 3 | 0,9 | 0,8 – 1,0 | 0,9 ± 0,1 | - |
| Distribuida (4 PC) | 5 | 2,3 | 1,2 – 22,2 | 6,2 ± 9,0 | 1,3 ± 0,7 |

Las tres variantes validan 192 de 192 transformador-mes contra la referencia y encuentran los mismos 42 críticos.

El monolito recorre las 151.372.800 filas de PostgreSQL en un solo hilo. La distribuida divide el trabajo con Fork/Join en 8 hilos sobre un almacén columnar. Ese almacén es una copia derivada de PostgreSQL que tarda 78 s en construirse una sola vez, y ese tiempo no entra en la tabla.

El rango de 1,2 a 22,2 s en 4 PC viene de la primera corrida de cada tanda, que lee el almacén desde el disco mecánico con la caché de páginas fría. El cálculo tarda 13,8 s en esa corrida y 0,6 s en la siguiente. No es un efecto de repartir en 4 PC: el nodo 4 corrió en la 205m05 en las dos variantes.

## Todos los escenarios de ingesta

La tabla completa, con media ± desviación de las repeticiones limpias, está en [`resumen-ingesta.md`](resumen-ingesta.md). Cada corrida dura 60 s y el simulador usa 8 hilos, salvo en el escenario de concurrencia. La columna `n` es el número de repeticiones usadas. En 4 PC algunos escenarios tienen más de 3, porque el supervisor repitió los que habían quedado con carga ajena.

## Condiciones y salvedades

| Variante | Corridas | Usadas | Excluidas |
|---|---|---|---|
| Monolito | 36 | 33 | 3 |
| Distribuida (1 PC) | 36 | 35 | 1 |
| Distribuida (4 PC) | 66 | 51 | 15 |

Una corrida se excluye en tres casos:
- empezó o terminó con la carga de la máquina alta, porque otro equipo estaba usando la sala;
- falló;
- es un fallo inducido cuyo corte no cayó dentro de la corrida.

La lista con el motivo de cada una está en [`excluidas.csv`](excluidas.csv), y el detalle de todas las corridas en [`corridas-detalle.csv`](corridas-detalle.csv).

- **Hardware.** La 205m05 tiene 8 núcleos, 31 GB de RAM y un disco mecánico de 7.200 rpm. Cada `COMMIT` o fsync espera una vuelta del disco (8,33 ms). La 205m04 tiene 8 núcleos y 31 GB.
- **Pool de hilos del monolito.** Usa un solo hilo de Ice, por diseño de la línea base. Con más hilos podría rendir más; es una amenaza a la validez que se declara en el informe.
- **Red.** En 1 PC todo va por `localhost`; en 4 PC, por la red local de la sala.
- **Success rate de 1,0 en ráfagas.** No significa que la variante aguante cualquier tasa. El simulador espera cada ACK, así que la saturación se ve en el throughput y en la latencia.
- **Máquinas compartidas.** Otros equipos usan la sala. Se midió la carga antes y después de cada corrida, en todas las PC que participaban.

## Dónde están los datos y cómo repetirlo

Las carpetas de resultados están en `data/raw/experimentos/`, que no se versiona, y en la U, en `~/ami_miguel/experimentos/`:

| Variante | Carpetas |
|---|---|
| Monolito | `20261127-160509-monolith`, `20261127-210351-monolith`, `20261128-083108-monolith` |
| Distribuida (1 PC) | `20261128-084428-distribuida-1pc`, `20261128-113500-distribuida-1pc` |
| Distribuida (4 PC) | `20261128-005709-distribuida-4pc`, `20261128-094324-distribuida-4pc`, `20261128-104247-distribuida-4pc` (en la 205m04) |

```bash
# Protocolo completo contra un destino (desde la PC del simulador)
src/simulador-ami/scripts/correr-experimento.sh --target monolith
src/simulador-ami/scripts/correr-experimento.sh \
  --target distributed --etiqueta distribuida-4pc \
  --endpoint "IRecepcionDatagramas:tcp -h 192.168.7.62 -p 10100"

# Tablas y gráficas de esta carpeta
python src/simulador-ami/scripts/analizar_experimentos.py <carpetas...> \
  --salida docs/experimentos/comparacion-20261128
```

Los orquestadores que levantaron los nodos en cada PC están en `src/simulador-ami/scripts/orquestacion-u/`.
