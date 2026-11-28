# AGENTS.md

Contexto operativo para cualquier agente que trabaje en este repositorio. Leerlo completo antes de tocar los datos, el importador o los módulos de `src/`.

## Resumen del proyecto

Proyecto Final de Ingeniería de Software IV (Universidad Icesi, 2026-2). Se compara una implementación monolítica de línea base contra una arquitectura distribuida con patrones (broker, maestro-trabajadores, Observer, Proxy) sobre un mismo dominio: telemetría AMI y balance energético mensual de un año de mediciones.

Los detalles funcionales y de arquitectura están en `README.md`. El esquema del dataset está en `data/README.md`. Este archivo documenta **qué se hizo con el dataset real, qué se decidió y por qué**, para no repetir trabajo ni contradecir decisiones ya validadas con datos.

El archivo tiene dos partes independientes:

| Parte | Contenido |
|---|---|
| Parte I. Datos (desde "Reglas duras" hasta "Convenciones de trabajo") | Dataset real, muestras, validaciones y trampas. Ya ejecutado y verificado |
| Parte II. Desarrollo (al final) | Plan de implementación del monolito base con ZeroC Ice, contrato Slice, patrones, despliegue en la U por ZeroTier y fases de trabajo |

## Reglas duras

| Regla | Motivo |
|---|---|
| El dataset de la universidad es de solo lectura | Es material compartido del curso; otro estudiante o el profesor puede estar usándolo |
| Nunca `sudo`, nunca instalar paquetes del sistema | La cuenta no es del proyecto y se puede romper el entorno compartido |
| Nunca escribir archivos dentro de `dataset_anual_completo/` | Incluye temporales: siempre fijar `temp_directory` a una carpeta propia |
| Nunca borrar el archivo `s` | Es un archivo ajeno; parece una salida parcial de un script del profesor |
| Los archivos grandes no se versionan | Git no debe cargar cientos de MB ni 47 GB |
| Nombres, documentación y commits en español, sin emojis | Estilo del repositorio |

## Ubicaciones

| Qué | Dónde |
|---|---|
| Repositorio | `~/Documents/ReposGit/proyecto-final-smartgrid-ami` (portátil) |
| Dataset original | `swarch@10.147.20.65:~/ingesoft_iv_proyecto_final_datos/dataset_anual_completo/` (PC de la U, ZeroTier) |
| Carpeta de trabajo usada para extraer | `swarch@10.147.20.65:~/ami_miguel/` (no borrar: se reutiliza como carpeta de despliegue, ver Parte II, D7) |
| Muestras grandes | `data/raw/muestra_ami/` (ignorado por Git) |
| Muestra pequeña versionada | `data/sample/dev_200k.parquet` |

Las variables de shell de la PC de la U no sobreviven al cierre de la terminal:

```bash
WORK="$HOME/ami_miguel"
DATOS="$HOME/ingesoft_iv_proyecto_final_datos/dataset_anual_completo"
```

## Dataset real: números verificados

| Dato | Valor |
|---|---|
| Filas de `telemetria_ami_piloto.csv` | 756.864.000 |
| Rango | 2025-01-01 00:00:00 a 2025-12-31 23:59:30 |
| Identificadores distintos (medidores + macromedidores) | 720 |
| Transformadores | 80 (20 por circuito) |
| Circuitos | 4: MT-01, MT-02, MT-03, MT-04 |
| Intervalo de lectura | 30 segundos |
| Lecturas por medidor y día | 2.880 |
| Tamaño del CSV | 47.3 GB |

La cuenta cuadra exacta: 720 × 365 × 2.880 = 756.864.000.

**Distinción crítica:** los 720 identificadores del dataset completo no son todos medidores de clientes. Cada transformador aporta 9 identificadores: 8 medidores de clientes y 1 macromedidor, es decir 640 + 80 = 720. En la muestra anual de 16 transformadores la proporción es 128 clientes + 16 macromedidores = 144. Los macromedidores se reconocen por el prefijo `MACRO-` y por la columna `macromedidor_id` de `transformadores.csv`.

En la muestra anual, `medidores.csv` tiene 128 filas y la telemetría 144 identificadores. No es un error de extracción: es la separación entre energía inyectada y energía registrada. Lo mismo aplica al dataset completo: `medidores.csv` trae 640 filas y la telemetría 720 identificadores.

### Códigos de evento reales

| `codigo_evento` | Filas en la muestra anual de 151.372.800 |
|---|---|
| `NORMAL` | 151.365.075 |
| `VOLTAGE_SAG` | 7.680 |
| `TAMPER_ALARM` | 45 |

Solo existen esos tres. El contrato R12 del proyecto define cinco (`NORMAL`, `VOLTAGE_DIP`, `OVERLOAD`, `LAST_GASP`, `TAMPER`), así que el importador debe mapear:

| Dataset | Contrato R12 |
|---|---|
| `NORMAL` | `NORMAL` |
| `VOLTAGE_SAG` | `VOLTAGE_DIP` |
| `TAMPER_ALARM` | `TAMPER` |
| — | `OVERLOAD`, `LAST_GASP`: no aparecen en el dataset; los genera el simulador |

### Balance de referencia

`balance_mensual_referencia.csv` tiene 960 filas (80 transformadores × 12 meses) con dos categorías:

| Categoría | Filas | Rango de pérdidas |
|---|---|---|
| `NORMAL (Pérdidas técnicas operativas)` | 918 | 3.01 % – 3.64 % |
| `ALTO RIESGO (Pérdidas no técnicas / Fraude severo)` | 42 | 16.71 % – 25.24 % |

## Muestras de trabajo

| Muestra | Ruta | Contenido | Tamaño |
|---|---|---|---|
| Mes completo | `data/raw/muestra_ami/mes_2025-01/` | Enero 2025, los 720 identificadores, los 80 transformadores y los 5 CSV pequeños | 453 MB |
| Año por transformador | `data/raw/muestra_ami/anual_16_transformadores/` | 16 transformadores × 12 meses: 151.372.800 filas, 128 medidores, 16 macromedidores | 1.1 GB |
| Desarrollo | `data/sample/dev_200k.parquet` | 200.000 filas aleatorias de enero, semilla 42 | 2.9 MB |
| Selección | `data/raw/muestra_ami/transformadores_seleccionados.csv` | Los 16 transformadores elegidos | 111 B |

Comprobaciones que deben seguir cumpliéndose:

| Comprobación | Valor esperado |
|---|---|
| Filas por identificador en la muestra anual | 1.051.200 (365 × 2.880) |
| Filas de macromedidores | 16.819.200 |
| Filas de medidores de clientes | 134.553.600 |
| Relación de `transformadores.csv` de la muestra | 17 líneas (cabecera + 16) |
| Relación de `balance_mensual_referencia.csv` de la muestra | 193 líneas (cabecera + 16 × 12) |

## Cómo se generó cada muestra

Herramienta: DuckDB v2.0.0, binario portátil en `$WORK/tools/duckdb`. En v2.0.0 el asset se llama `duckdb-cli-linux-amd64.tar.gz` (no `.zip` como en versiones anteriores).

Ajustes comunes a todas las consultas:

```sql
SET memory_limit='8GB';
SET preserve_insertion_order=false;
SET temp_directory='$WORK/tmp';
```

### 1. Mes completo

```sql
COPY (
  SELECT * FROM read_csv_auto('$DATOS/telemetria_ami_piloto.csv')
  WHERE CAST("timestamp" AS TIMESTAMP) >= TIMESTAMP '2025-01-01'
    AND CAST("timestamp" AS TIMESTAMP) <  TIMESTAMP '2025-01-01' + INTERVAL 1 MONTH
) TO '$OUT/telemetria.parquet' (FORMAT PARQUET, COMPRESSION ZSTD);
```

### 2. Muestra de desarrollo

```sql
COPY (
  SELECT * FROM read_parquet('$OUT/telemetria.parquet')
  USING SAMPLE 200000 ROWS (reservoir, 42)
) TO '$WORK/salida/dev_200k.parquet' (FORMAT PARQUET, COMPRESSION ZSTD);
```

### 3. Selección de transformadores

Dos con más pérdidas y dos con menos pérdidas **por circuito**, según el promedio anual de `porcentaje_perdidas`:

```sql
WITH ref AS (
  SELECT transformer_id, circuit_id, AVG(porcentaje_perdidas) AS promedio
  FROM read_csv_auto('$DATOS/balance_mensual_referencia.csv')
  GROUP BY 1, 2
),
ranking AS (
  SELECT *,
         row_number() OVER (PARTITION BY circuit_id ORDER BY promedio DESC) AS alto,
         row_number() OVER (PARTITION BY circuit_id ORDER BY promedio ASC)  AS bajo
  FROM ref
)
SELECT transformer_id FROM ranking WHERE alto <= 2 OR bajo <= 2 ORDER BY transformer_id;
```

Resultado: 16 transformadores, no 8, porque el dataset tiene 4 circuitos.

| Circuito | Transformadores seleccionados |
|---|---|
| MT-01 | T-102, T-110, T-111, T-115 |
| MT-02 | T-205, T-208, T-213, T-215 |
| MT-03 | T-303, T-307, T-308, T-315 |
| MT-04 | T-401, T-409, T-410, T-412 |

### 4. Año completo de esos 16

```sql
COPY (
  SELECT t.* FROM read_csv_auto('$DATOS/telemetria_ami_piloto.csv') t
  WHERE t.transformer_id IN (
    SELECT transformer_id
    FROM read_csv_auto('$WORK/salida/transformadores_seleccionados.csv')
  )
) TO '$OUT2/telemetria.parquet' (FORMAT PARQUET, COMPRESSION ZSTD);
```

### 5. CSV pequeños recortados

Se filtran `transformadores.csv`, `medidores.csv` y `balance_mensual_referencia.csv` por los 16 elegidos, y `circuitos.csv` por los circuitos que resulten de esos transformadores (nunca escritos a mano). `eventos_cuadrillas.csv` se copia completo porque es de 880 bytes y puede mencionar cualquier circuito.

## Decisiones tomadas y justificación

1. **No copiar los 47 GB.** Se extraen muestras; la transferencia es por ZeroTier, el disco del portátil es limitado y el dataset vive en una máquina compartida.
2. **Tres muestras con propósitos distintos.** Un mes completo para validar contra la referencia, el año de 16 transformadores para el análisis anual y las pruebas de rendimiento, y 200.000 filas para desarrollar sin esperas.
3. **Parquet con ZSTD en lugar de CSV.** El mes completo pasa de unos 4 GB en CSV a 453 MB, y las consultas sobre 151 millones de filas responden en segundos.
4. **DuckDB portátil en la carpeta personal.** Un solo binario, sin `sudo`, sin tocar `PATH`, sin instalar nada en el sistema.
5. **Selección de transformadores por circuito, no global.** Tomar los extremos globales habría concentrado la muestra en MT-01 y MT-04. Por circuito se cubren los cuatro y se garantiza variedad de casos.
6. **Incluir los casos críticos.** Los 16 elegidos incluyen los cinco transformadores con pérdidas altas (T-102 18.87 %, T-115 15.88 %, T-205 9.03 %, T-308 15.42 %, T-412 17.67 %) y once con pérdidas normales de 3 %. Así la muestra sirve para probar la clasificación, no solo el cálculo.
7. **Conservar todos los medidores de cada transformador.** Si se muestrearan medidores al azar, el balance dejaría de cuadrar contra la referencia.
8. **Umbral de clasificación del 8 %.** Es el valor ya documentado en `README.md` y cae dentro del hueco real del dataset (ver más abajo), así que reproduce la referencia sin ajustes.
9. **`data/raw/` ignorado y `data/sample/` versionado.** Solo el Parquet de 2.9 MB entra a Git. El `.gitignore` tiene la excepción `!data/sample/*.parquet` después de `*.parquet`.
10. **Carpeta llamada `anual_16_transformadores`.** El nombre refleja el contenido real; la carpeta `anual_8_transformadores` quedó obsoleta y se eliminó.

## Validación ya hecha

Enero 2025, los 80 transformadores, contra `balance_mensual_referencia.csv` (mes 1):

| Magnitud | Diferencia máxima observada |
|---|---|
| Energía registrada por clientes (`MAX − MIN`, excluyendo `MACRO%`) | −0.2 kWh sobre ~25.000 kWh |
| Energía inyectada (`MAX − MIN` de `MACRO%`) | −0.5 kWh sobre ~26.000 kWh |
| Diferencia relativa | −0.001 % en los 80 casos |

Interpretación: el −0.001 % es exactamente un intervalo de lectura. Enero tiene 2.678.400 segundos y 30 / 2.678.400 = 0.00112 %. Es el corte del borde del mes, no un error de fórmula.

Conclusión: la fórmula de energía es correcta y la separación macromedidor / clientes también. Una implementación puede exigir tolerancia de 0.01 % sin falsos positivos.

## Hallazgos sobre la clasificación

- Un mismo transformador alterna de categoría mes a mes. No hay transformadores permanentemente críticos.
- Los valores se agrupan en dos bandas: 3.01–3.64 % y 16.71–25.24 %. No existe ningún mes intermedio.
- Por eso cualquier umbral entre 3.64 % y 16.71 % reproduce la referencia bit a bit; el 8 % del `README.md` es una elección válida y ya documentada.
- Los 42 meses en `ALTO RIESGO` pertenecen a cinco transformadores. Confirmados en la consulta: T-102 con 10 meses, T-115 con 7 y T-412 con 11; T-205 y T-308 aportan los 14 restantes.
- Hay 45 eventos `TAMPER_ALARM` en la muestra anual y 42 meses clasificados como alto riesgo. Se planteó la hipótesis de que la categoría dependía de la alarma de manipulación. **Hipótesis refutada (2026-11-16)** con el balance del monolito sobre la muestra anual (corrida 2, tabla `balance_mensual`):

| Clasificación | Meses | Meses con TAMPER | Alarmas TAMPER | Rango de pérdidas |
|---|---|---|---|---|
| CRÍTICO | 42 | 5 | 45 | 16.71 % – 25.24 % |
| NORMAL | 150 | 0 | 0 | 3.01 % – 3.64 % |

  Las 45 alarmas caen en 5 meses, 9 en un único mes de cada transformador crítico (T-102, T-115, T-205, T-308, T-412); 37 de los 42 meses críticos no tienen ninguna. La clasificación depende solo del porcentaje. Lo que sí se cumple es que nunca hay alarmas en un mes normal, así que la alarma es una señal coherente pero no la causa. La estrategia por defecto queda en `umbral`; `umbral_y_alarma` da exactamente el mismo resultado en este dataset (42 críticos, validación 192/192). Meses críticos por transformador: T-102 10, T-115 7, T-205 5, T-308 9, T-412 11.

  Consulta original con la que se planteó la hipótesis:

```sql
WITH alarmas AS (
  SELECT transformer_id,
         month(CAST("timestamp" AS TIMESTAMP)) AS mes,
         COUNT(*) AS alarmas
  FROM read_parquet('$OUT2/telemetria.parquet')
  WHERE codigo_evento = 'TAMPER_ALARM'
  GROUP BY 1, 2
)
SELECT r.transformer_id, r.mes,
       ROUND(r.porcentaje_perdidas, 2) AS pct,
       CASE WHEN r.clasificacion_analitica LIKE 'ALTO%' THEN 'ALTO' ELSE 'NORMAL' END AS clase,
       COALESCE(a.alarmas, 0) AS alarmas
FROM read_csv_auto('$OUT2/balance_mensual_referencia.csv') r
LEFT JOIN alarmas a ON a.transformer_id = r.transformer_id AND a.mes = r.mes
WHERE r.transformer_id IN ('T-102','T-115','T-205','T-308','T-412')
ORDER BY r.transformer_id, r.mes;
```

Si se confirma, el clasificador del proyecto debe incorporar la alarma como señal, además del umbral.

## Trampas conocidas

| Trampa | Qué pasa | Qué hacer |
|---|---|---|
| `MAX(clasificacion_analitica)` | Devuelve el valor alfabéticamente mayor, no el más frecuente, y todo parece `NORMAL` | Usar `string_agg(DISTINCT ...)` o conteos |
| Sumar `energia_acumulada_kwh` | Es un acumulado, no un consumo por intervalo | Usar `MAX − MIN` por medidor y mes |
| Contar medidores sin separar `MACRO%` | 144 parece un error frente a 128 de `medidores.csv` | Separar por prefijo antes de sumar |
| Sumar energía de macromedidores con la de clientes | Duplica la energía inyectada | Macromedidor = inyectada; clientes = registrada |
| Cerrar la terminal de la PC de la U | Se pierden `$WORK`, `$DATOS`, `$OUT`, `$OUT2` | Volver a exportarlas; los archivos no se pierden |
| Correr una consulta de 47 GB en primer plano | Se corta al cerrar la terminal | `nohup ... &` con log y PID, o `tmux` si está instalado (no lo está en esa máquina) |
| Pegar bloques largos en la terminal | El texto se corta y quedan comandos a medias | Guardar la consulta en un `.sql` y ejecutar `duckdb < archivo.sql` |
| Espacio después de `\` al partir un comando | Rompe la continuación de línea y ejecuta el resto como comando aparte | El `\` debe ser el último carácter de la línea |
| `*.parquet` en `.gitignore` | Bloquea también la muestra que sí debe versionarse | Excepción `!data/sample/*.parquet` |
| Nombre de asset de DuckDB | En v2.0.0 es `.tar.gz`, no `.zip` | `duckdb-cli-linux-amd64.tar.gz` con `tar -xzf` |

## Pendientes

1. ~~Confirmar la hipótesis de `TAMPER_ALARM`~~. Refutada; ver "Hallazgos sobre la clasificación".
2. ~~Escribir el importador~~. Hecho en el monolito y en la distribuida (`ImportadorDatosPiloto`, con particiones mensuales).
3. Balance mensual: hecho y validado en el monolito (enero 80/80 y año de 16 transformadores 192/192) y en la distribuida (192/192 con Fork/Join).
4. ~~Umbral configurable~~. `perdidas.umbral_critico_pct` en `application.yaml` y `arquitectura.yaml`.
5. Medir en la U los tiempos de las dos implementaciones sobre `anual_16_transformadores` para la comparación experimental del informe (guion en `docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md`).
6. Incorporar las cifras de este documento al informe y al anexo de uso de IA.

## Convenciones de trabajo

- Commits en formato `Tipo(Alcance): descripción`, en español y sin emojis. Los que ya se usaron: `Chore`, `Docs`, `Datos`, `Refactor`.
- `main` se mantiene estable; el trabajo va en `feat/...`, `fix/...` o `docs/...`.
- Todo dato que se afirme en el informe debe poder rastrearse a un archivo del repositorio o a una consulta de este documento.
- Antes de dar por buena una extracción, verificar los conteos de la sección de muestras. Un Parquet a medias tiene el tamaño correcto a la vista pero menos filas.

---

# Parte II. Desarrollo

Esta parte es el plan de implementación. Empieza por el **monolito base**, que es la pieza más simple, sirve para entender los datos de punta a punta y es el control experimental contra el que se mide la arquitectura distribuida. Todo lo que diga "decisión" ya está tomado; lo que diga "pendiente" hay que confirmarlo antes de construir encima.

## D1. Qué pide el enunciado, en términos de código

Fuente: `docs/enunciado/Proyecto_Final_SmartGrid_AMI.pdf`, sección 2.4 (Fase 4) y sección 4 (entrega y sustentación).

| # | Exigencia del enunciado | Módulo | Qué hay que poder demostrar |
|---|---|---|---|
| 1 | Monolito: recibir y procesar **de forma directa y síncrona** los datagramas del simulador, persistir lecturas y actualizar el estado de la red | `src/monolito-base` | Un datagrama entra, se guarda en PostgreSQL, cambia el estado del transformador y se responde ACK, todo en la misma llamada |
| 2 | Monolito: análisis **secuencial** del año de mediciones, balance mensual y % de pérdidas | `src/monolito-base` | Reproduce `balance_mensual_referencia.csv` con tolerancia de 0.01 % |
| 3 | Distribuida con los patrones de las Fases 2 y 3 | `src/arquitectura-distribuida` | Los mismos resultados, con los patrones reconocibles en el código |
| 4 | Simulador concurrente de medidores, macromedidores y terminales con datagramas R12 y eventos críticos, contra **cualquiera** de las dos implementaciones | `src/simulador-ami` | Cambiar de destino sin cambiar el tráfico generado |
| 5 | Balance por transformador **y por circuito**, con clasificación automática de críticos | Ambas | Tabla de transformadores y circuitos críticos por mes |
| 6 | Consola que refleje en tiempo real el estado por **zona** | Ambas | Monolito por consulta periódica; distribuida por Observer |
| 7 | Validación experimental en las mismas condiciones de hardware y red | Ambas + simulador | Latencia, throughput, success rate y missing rate en tiempo real; tiempo total y uso de recursos en el análisis anual |
| 8 | Scripts de despliegue e instrucciones paso a paso para reproducir experimentos y cargar el dataset | Los tres | Otra persona puede repetir la corrida con el `README.md` |
| 9 | Sustentación con demostración **en vivo** de ambas implementaciones | Los tres | Arranque con un solo script, sin pasos manuales frágiles |

La rúbrica pone el 35 % en implementación, despliegue y validación experimental. El monolito no da puntos por sí solo: da la línea base sin la cual las gráficas comparativas no existen. Por eso debe ser **correcto y medible**, no sofisticado.

## D2. Decisiones de base

| # | Decisión | Justificación |
|---|---|---|
| 1 | **ZeroC Ice 3.7.10** como middleware en los tres módulos | Es el middleware visto en clase (ejemplo `helloworld`) y el que aparece en todos los entornos del Deployment de 5 nodos. Es la versión instalada en el portátil (`slice2java --version` → 3.7.10) |
| 2 | **Un único contrato Slice** en `src/contrato/AMI.ice`, compilado por cada módulo | Satisface "las implementaciones solo comparten el formato del datagrama": se comparte el `.ice`, no clases de negocio. Si el simulador y las dos implementaciones no usan el mismo contrato, la comparación no es válida |
| 3 | El monolito también recibe por **Ice en `tcp -p 9000`**, no por TCP crudo | El simulador queda idéntico para ambos destinos; solo cambia el endpoint. Así lo que se mide es la arquitectura (síncrono vs. broker), no el protocolo. Corrige lo que dicen `src/monolito-base/README.md` y `application.yaml` |
| 4 | El monolito **no** usa broker, colas, Observer, Fork/Join ni gateway | Es el control experimental: "único proceso, sin colas asíncronas ni distribución de carga" |
| 5 | Ice se toma de Maven (`com.zeroc:ice:3.7.10`) y cada módulo produce un **jar ejecutable con dependencias** (shadow) | En la PC de la U solo hace falta Java 21. No se instala nada ni se toca el sistema |
| 6 | El jar se **compila en el portátil** y se copia a la U | En Ice 3.7 el plugin de Gradle necesita `slice2java` instalado, y en la U no se puede instalar. En el portátil sí está |
| 7 | **PostgreSQL** para lecturas, topología, estado, alarmas y balances | Es lo que dice el Deployment (`JDBC :5432`) y lo que pide el enunciado ("persistiendo las lecturas en base de datos") |
| 8 | Lectura de Parquet y CSV con **DuckDB JDBC** (`org.duckdb:duckdb_jdbc`) y carga a PostgreSQL con **`COPY ... FROM STDIN`** (`CopyManager` del driver) | Un solo jar, sin Hadoop ni instalación. `COPY` es órdenes de magnitud más rápido que `INSERT` fila a fila para 151 millones de filas |
| 9 | Configuración en YAML con **SnakeYAML**; propiedades de Ice dentro del mismo YAML y pasadas a `InitializationData` | Regla de `src/README.md`: sin valores fijos en el código |
| 10 | Consola del monolito con **`com.sun.net.httpserver`** del JDK y una página HTML que consulta cada `polling_ms` | Cero dependencias. El polling es el contraste deliberado con el Observer de la distribuida |
| 11 | El **código** se comparte por Git (push en el portátil, `git pull` en la U); **ZeroTier** se usa para SSH, `scp` y el tráfico Ice y HTTP entre máquinas | Git deja trazabilidad; ZeroTier da una red privada entre el portátil y la PC de la U sin abrir puertos públicos |
| 12 | Puertos siempre **mayores que 1024** en la U | Sin `sudo` no se puede abrir el 443. La consola HTTPS de la distribuida usará 8443 (ver D9) |

### Dependencias previstas

| Dependencia | Coordenada | Uso |
|---|---|---|
| Ice | `com.zeroc:ice:3.7.10` | Runtime de Ice |
| Generación Slice | Tarea `Exec` propia (`compilarSlice`) que llama a `slice2java` | Se descartó el plugin `ice-builder`: es de 2020, depende igual de `slice2java` y la tarea propia se explica en tres líneas |
| PostgreSQL | `org.postgresql:postgresql:42.7.4` | JDBC y `PGCopyOutputStream` para `COPY` |
| DuckDB | `org.duckdb:duckdb_jdbc:1.1.3` | Leer Parquet y CSV del dataset en el importador (con `jdbc_stream_results=true`) |
| YAML | `org.yaml:snakeyaml:2.3` | Configuración |
| Pruebas | `org.junit.jupiter:junit-jupiter` 5.11.3 (BOM) | Pruebas unitarias |
| Empaquetado | Plugin `com.gradleup.shadow` 8.3.5 | Jar con dependencias (`*-all.jar`) |

Las versiones están fijadas en `src/build.gradle` y en el `build.gradle` de cada módulo. El build es un solo proyecto de Gradle en `src/` con un subproyecto por módulo; el contrato se compila dentro de cada subproyecto, así que no hay clases compartidas.

## D3. Cómo se traducen los datos al modelo del sistema

Esto es lo que el código debe respetar. Todo sale de la Parte I y de `data/README.md`.

### Entidades

| Entidad | Origen | Notas para el código |
|---|---|---|
| `Circuito` | `circuitos.csv` | 4 circuitos. La columna `zona` es la **zona del operador** (Comuna 2, 22, 3 y 8): de ahí salen las zonas de la consola, no de una lista escrita a mano |
| `Transformador` | `transformadores.csv` | Tiene `circuit_id` y `macromedidor_id` (`MACRO-T-xxx`). 80 en total, 16 en la muestra anual |
| `Medidor` | `medidores.csv` + macromedidores de `transformadores.csv` | Se guardan **los dos tipos** en la misma tabla con una marca `es_macromedidor`. Así se cumple la regla de integridad "todo `meter_id` de la telemetría existe" sin romper la separación inyectada / registrada |
| `Lectura` | `telemetria.parquet` o datagrama del simulador | Los 7 campos de R12 |
| `Alarma` | Lecturas con evento crítico | Ciclo `ABIERTA → ATENDIDA → NORMALIZADA` |
| `EstadoTransformador` | Derivado de las lecturas | Último voltaje, última potencia, alarmas abiertas y color en la consola |
| `BalanceMensual` | Calculado | Por transformador y mes; se agrega por circuito |
| `ReporteCuadrilla` | `eventos_cuadrillas.csv` | Opcional para el monolito; sirve para la terminal de campo del simulador |

### Reglas de traducción

| Tema | Regla | Por qué |
|---|---|---|
| Nombres de columnas | El importador lee los nombres del dataset (`voltaje_rms`, `potencia_activa_kw`, ...) y el dominio usa los del contrato R12 | Tabla de equivalencias de `data/README.md` |
| Eventos | `NORMAL → NORMAL`, `VOLTAGE_SAG → VOLTAGE_DIP`, `TAMPER_ALARM → TAMPER`. Un código desconocido se rechaza y se cuenta, no se descarta en silencio | Parte I, "Códigos de evento reales". `OVERLOAD` y `LAST_GASP` solo llegan desde el simulador |
| Eventos críticos | `LAST_GASP` y `TAMPER` | Contrato R12 del `README.md` |
| Zona horaria | El dataset no trae zona. Se interpreta como `America/Bogota` (UTC−5, sin horario de verano) y viaja en Ice como milisegundos desde época | R12 pide ISO-8601 con zona. Un `long` es más compacto y no se presta a errores de formato |
| Energía mensual | `MAX(energia) − MIN(energia)` por medidor y mes, nunca suma | Parte I, "Trampas conocidas" |
| Inyectada vs. registrada | Macromedidor (`MACRO-%`) = inyectada; resto = registrada | Parte I |
| Clave de idempotencia | `(meter_id, timestamp)` | Un medidor produce una sola lectura por instante. Ver la inconsistencia I6 en D9 |
| Umbral | 8 % configurable en YAML | Parte I, decisión 8 |

## D4. Contrato Slice (borrador)

Archivo: `src/contrato/AMI.ice`. Los nombres de las interfaces siguen los del Deployment (`IRecepcionDatagramas`) para que el código se pueda rastrear al diagrama. En Slice los enumeradores van en CamelCase; el mapeo al texto R12 (`VOLTAGE_DIP`, `LAST_GASP`) se hace en los bordes.

```slice
#pragma once

module ami
{
    enum CodigoEvento { Normal, VoltageDip, Overload, LastGasp, Tamper };

    // Datagrama R12. timestampMs: milisegundos desde época, hora de Bogotá en el origen.
    struct Datagrama
    {
        string meterId;
        string transformerId;
        long timestampMs;
        double voltageRms;
        double activePower;
        double cumulativeKwh;
        CodigoEvento eventCode;
    };
    sequence<Datagrama> LoteDatagramas;

    enum ResultadoAck { Aceptado, Duplicado, Rechazado };

    struct Ack
    {
        ResultadoAck resultado;
        string detalle;          // motivo del rechazo; vacío si se aceptó
        long procesadoMs;        // instante en que el servidor terminó de guardar
    };
    sequence<Ack> LoteAcks;

    // Entrada de todos los datagramas. Puerto 9000 en ambas implementaciones.
    interface IRecepcionDatagramas
    {
        Ack enviar(Datagrama d);
        LoteAcks enviarLote(LoteDatagramas lote);
    };
};
```

| Decisión del contrato | Motivo |
|---|---|
| `Duplicado` es una respuesta válida, no un error | El emisor reintenta los críticos; un reintento que ya estaba guardado debe recibir ACK para que deje de reintentar |
| `Rechazado` en el ACK en vez de lanzar excepción | En un lote, un datagrama inválido no debe tumbar los demás |
| `enviarLote` | Una llamada remota por lectura limita el throughput por la latencia de red, sobre todo por ZeroTier. El lote permite medir ambas cosas |
| Sin campo de origen (medidor, macro, terminal) | R12 tiene 7 campos. Si la terminal de campo necesita algo más, se agrega una operación aparte (`reportarEventoCampo`), no un campo nuevo en el datagrama. Pendiente P5 |

La distribuida agregará al mismo archivo (o a otro `.ice` del mismo módulo `ami`) las interfaces `IEjecucionBalance` e `IConsultaIndicadores` del Deployment. El monolito no las necesita: el balance se lanza por línea de comandos o desde la consola.

## D5. Diseño del monolito base

### Estructura

```text
src/
├── contrato/
│   └── AMI.ice
└── monolito-base/
    ├── build.gradle
    ├── settings.gradle
    ├── gradlew, gradle/wrapper/          Wrapper: en la U no hace falta Gradle
    ├── config/application.yaml
    ├── sql/esquema-monolito.sql
    ├── scripts/                          Arranque, parada, importación y despliegue
    └── src/
        ├── main/java/co/edu/icesi/ami/monolito/
        │   ├── Aplicacion.java           main con subcomandos: servir | importar | balance | validar
        │   ├── config/                   Lectura del YAML y propiedades de Ice
        │   ├── dominio/                  Lectura, CodigoEvento, Circuito, Transformador, Medidor,
        │   │                             Alarma, EstadoTransformador, BalanceMensual
        │   ├── ingesta/                  RecepcionDatagramasI (servant Ice), ValidadorDatagrama,
        │   │                             TraductorDatagrama (Slice → dominio)
        │   ├── topologia/                CatalogoTopologia: circuitos, transformadores y medidores en memoria
        │   ├── estado/                   EstadoRed: estado por transformador y circuito
        │   ├── persistencia/             RepositorioLecturas, RepositorioAlarmas,
        │   │                             RepositorioTopologia, RepositorioBalance (JDBC)
        │   ├── importacion/              ImportadorDatosPiloto, MapeoEventosDataset
        │   ├── analitica/                CalculadorBalanceSecuencial, ClasificadorPerdidas y sus estrategias,
        │   │                             ValidadorContraReferencia
        │   ├── consola/                  ServidorConsola (HTTP), controladores JSON
        │   └── metricas/                 RegistroMetricas → CSV
        ├── main/resources/consola/       index.html, app.js, estilos.css
        └── test/java/...                 Pruebas unitarias con datos sintéticos
```

### Subcomandos

| Comando | Qué hace |
|---|---|
| `servir --config config/application.yaml` | Levanta el adaptador Ice en `:9000` y la consola en `:8080` |
| `importar --config ... --origen <carpeta de muestra>` | Crea el esquema si falta, carga topología y telemetría histórica |
| `balance --config ... --anio 2025` | Calcula el balance anual secuencial, clasifica y guarda; imprime tiempo total y filas leídas |
| `validar --config ... --referencia <balance_mensual_referencia.csv>` | Compara el último balance contra la referencia y falla si alguna diferencia supera la tolerancia |

### Flujo de un datagrama (síncrono)

```text
Simulador ──Ice enviar()──▶ RecepcionDatagramasI (hilo del pool de Ice)
                              1. ValidadorDatagrama: medidor y transformador existen, valores en rango
                              2. TraductorDatagrama: Slice → Lectura del dominio
                              3. BEGIN
                                   INSERT INTO lectura_tiempo_real ... ON CONFLICT DO NOTHING
                                   si es crítico: INSERT INTO alarma ... ON CONFLICT DO NOTHING
                                   UPDATE estado_transformador
                                 COMMIT
                              4. EstadoRed en memoria se actualiza
                              5. RegistroMetricas: tiempo desde la llegada hasta el COMMIT
                            ◀──── Ack(Aceptado | Duplicado | Rechazado)
```

El ACK se responde **después** del `COMMIT`. Si la base de datos está lenta, el simulador lo nota: ese es justamente el costo del acoplamiento que la distribuida debe mejorar.

**Pool de hilos de Ice.** `Ice.ThreadPool.Server.Size` va en el YAML. Recomendación: **1** en la línea base, porque representa literalmente el procesamiento síncrono y sin distribución de carga que pide el enunciado. Se documenta en el informe como amenaza a la validez y, si hay tiempo, se corre también con 4 para mostrar la sensibilidad. Pendiente P3.

### Esquema de base de datos (`sql/esquema-monolito.sql`)

| Tabla | Columnas principales | Clave / índice | Comentario |
|---|---|---|---|
| `circuito` | `circuit_id`, `nombre`, `subestacion_id`, `zona`, `tension_kv` | PK `circuit_id` | |
| `transformador` | `transformer_id`, `circuit_id`, `macromedidor_id`, `capacidad_kva`, `latitud`, `longitud`, `barrio` | PK `transformer_id` | |
| `medidor` | `meter_id`, `transformer_id`, `tipo_usuario`, `estrato`, `latitud`, `longitud`, `es_macromedidor` | PK `meter_id` | Incluye los 80 (o 16) macromedidores |
| `lectura_historica` | `meter_id`, `transformer_id`, `ts timestamptz`, `voltaje_rms real`, `potencia_kw real`, `energia_kwh double precision`, `codigo_evento smallint` | Sin PK ni índices | El dataset del año. El balance del monolito la recorre completa, así que un índice no se usaría; una PK sobre 151 millones de filas cuesta varios GB y ralentiza el `COPY`. El dataset ya viene limpio |
| `lectura_tiempo_real` | Mismas columnas + `recibido_en` | PK `(meter_id, ts)` | Lo que llega del simulador. La PK es la idempotencia |
| `alarma` | `id`, `meter_id`, `transformer_id`, `ts`, `codigo_evento`, `estado`, `abierta_en`, `cerrada_en` | `UNIQUE (meter_id, ts, codigo_evento)` | |
| `estado_transformador` | `transformer_id`, `ultimo_ts`, `ultimo_voltaje`, `ultima_potencia`, `alarmas_abiertas`, `estado` | PK `transformer_id` | La consola lee de aquí |
| `balance_mensual` | `anio`, `mes`, `transformer_id`, `circuit_id`, `energia_inyectada`, `energia_registrada`, `perdidas_kwh`, `porcentaje`, `clasificacion`, `id_corrida` | PK `(id_corrida, anio, mes, transformer_id)` | |
| `corrida_balance` | `id_corrida`, `implementacion`, `inicio`, `fin`, `filas_leidas`, `duracion_ms`, `estrategia`, `umbral` | PK `id_corrida` | Evidencia para la Sección 5 |

Separar `lectura_historica` de `lectura_tiempo_real` tiene una segunda ventaja: las lecturas del simulador nunca contaminan el balance que se valida contra la referencia.

La tabla histórica del monolito **no se particiona**. El particionado por mes es una decisión de la distribuida (`AlmacenHistoricoParticionado` del Deployment) y forma parte de lo que se compara.

### Balance anual secuencial

1. Una sola consulta en streaming: `SELECT meter_id, transformer_id, ts, energia_kwh FROM lectura_historica`, con `autocommit` apagado y `fetchSize` de 10.000 para que PostgreSQL entregue por cursor y no cargue todo en memoria.
2. Un solo hilo recorre las filas y mantiene en un `HashMap` el mínimo y el máximo de energía por `(meter_id, mes)`.
3. Al terminar: energía por medidor y mes = máximo − mínimo; inyectada = macromedidor del transformador; registrada = suma de los demás; pérdidas y porcentaje con la fórmula del enunciado.
4. Agregado por circuito: suma de inyectadas y de registradas de sus transformadores, y porcentaje del circuito.
5. Clasificación con la estrategia configurada; se guarda todo en `balance_mensual` con su `id_corrida`.

**Por qué el cálculo se hace en Java y no con `GROUP BY` en SQL:** PostgreSQL paraleliza las agregaciones por su cuenta (`max_parallel_workers_per_gather`), y eso mezclaría paralelismo dentro de la "línea base secuencial". Recorrer las filas en un hilo es la versión honesta del monolito. Por la misma razón, la sesión del monolito fija `SET max_parallel_workers_per_gather = 0`.

**Memoria:** el mapa tiene como máximo 720 medidores × 12 meses = 8.640 entradas. No hay riesgo de memoria aunque se lean 756 millones de filas.

### Patrones de diseño en el monolito

El monolito no aplica los patrones arquitectónicos de distribución (es el control), pero sí puede y debe estar bien diseñado por dentro. Cada patrón tiene que resolver algo concreto; no se ponen patrones de adorno.

| Patrón | Dónde | Qué resuelve |
|---|---|---|
| Arquitectura en capas (estilo) | Paquetes `ingesta` → `estado` / `analitica` → `persistencia` | Una capa solo llama a la de abajo. Es el estilo del monolito y el punto de partida del refinamiento |
| Repository | `persistencia/Repositorio*` | Aísla el SQL del dominio. Permite probar la analítica con repositorios en memoria |
| Strategy | `analitica/ClasificadorPerdidas` con `ClasificacionPorUmbral` y `ClasificacionPorUmbralYAlarma`, elegida en el YAML | Resuelve la hipótesis pendiente de `TAMPER_ALARM` (Parte I) sin cambiar el calculador: si se confirma, solo se cambia la estrategia |
| Adapter | `importacion/MapeoEventosDataset` y `ingesta/TraductorDatagrama` | Adaptan dos formatos externos (CSV/Parquet del dataset y structs de Slice) al mismo modelo de dominio |
| Servant y proxy de Ice | `ingesta/RecepcionDatagramasI` y el `IRecepcionDatagramasPrx` del simulador | Es el patrón Proxy remoto que trae Ice: el simulador llama como si fuera local. Se menciona porque es lo que permite que el simulador sea el mismo para ambas implementaciones |

Patrones que **no** van en el monolito y por qué:

| Patrón | Dónde aparece en cambio | Qué se pierde en el monolito (lo que se mide) |
|---|---|---|
| Broker y Asynchronous Queuing | Distribuida, `BusEventosAMI` | Sin cola, una ráfaga se convierte en latencia o en timeouts del simulador |
| Reliable Messaging del lado servidor (cola durable, cola muerta) | Distribuida | Si el proceso cae, lo que no alcanzó a guardarse se pierde; el simulador lo ve como missing |
| Observer | Distribuida, `PublicadorTiempoReal` | La consola se entera con hasta `polling_ms` de atraso |
| Fork/Join | Distribuida, `CalculadorBalanceEnergetico` | El balance usa un solo núcleo |
| Proxy de gateway | Distribuida, `APIServiciosExternos` | No hay acceso para terceros |

### Consola del monolito

| Ruta | Respuesta |
|---|---|
| `GET /` | `index.html`: tabla por zona con circuitos y transformadores coloreados por estado, y lista de alarmas abiertas |
| `GET /api/zonas` | Las 4 zonas de `circuitos.csv` |
| `GET /api/estado?zona=...` | Estado de los transformadores de esa zona |
| `GET /api/alarmas?estado=ABIERTA` | Alarmas |
| `GET /api/balance?anio=2025` | Último balance por transformador y circuito, con críticos marcados |
| `GET /api/metricas` | Contadores de la corrida actual |

La página hace `fetch` cada `consola.polling_ms` (5.000 ms en `application.yaml`). La consola no tiene usuarios ni sesiones en el monolito; la autenticación es parte de la distribuida.

### Métricas

| Métrica | Dónde se mide | Archivo |
|---|---|---|
| Tiempo de procesamiento por datagrama (llegada → `COMMIT`) | Servidor | `resultados/monolito.csv` |
| Throughput (datagramas aceptados por segundo) | Servidor, por intervalo de `intervalo_reporte_s` | `resultados/monolito.csv` |
| Aceptados, duplicados y rechazados | Servidor | `resultados/monolito.csv` |
| Latencia de extremo a extremo (envío → ACK) | Simulador | `resultados/simulador.csv` |
| Missing rate (timeouts sin ACK) | Simulador | `resultados/simulador.csv` |
| Tiempo total del balance, filas leídas | Servidor | Tabla `corrida_balance` y `resultados/balance.csv` |
| CPU y memoria del balance | `/usr/bin/time -v` sobre el subcomando, más `OperatingSystemMXBean` | `resultados/balance-recursos.txt` |

Los tiempos se toman con `System.nanoTime()`. Las latencias se guardan crudas y los percentiles (p50, p95, p99) se calculan después con Python, no dentro del servidor.

## D6. Simulador mínimo (necesario para probar el monolito)

No se puede probar la ingesta sin simulador, así que una versión mínima se construye en paralelo con el monolito. La versión completa (terminales, fallos inducidos) puede crecer después.

| Aspecto | Decisión |
|---|---|
| Identificadores | Lee `medidores.csv` y `transformadores.csv` de la muestra, así todo datagrama apunta a un medidor que existe |
| Concurrencia | Un `ExecutorService` de N hilos; cada hilo maneja un subconjunto de medidores (Producer + Thread pool del Deployment) |
| Energía | Cada medidor simulado mantiene su acumulado y lo incrementa según la potencia, para que los datos sean coherentes |
| Eventos | Probabilidades de `simulacion.yaml`, más la opción de forzar N eventos críticos |
| Modos | `nominal` (ritmo fijo), `rafaga` (N datagramas por segundo durante T segundos) y `replay` (reenvía filas reales del Parquet a velocidad acelerada) |
| Reintento | Los críticos se reintentan con espera exponencial hasta recibir ACK; los normales no. Es igual para ambos destinos |
| Destino | `--target monolith` o `--target distributed` solo cambia el proxy Ice (`IRecepcionDatagramas:tcp -h <host> -p 9000`) |
| Semilla | `seed` del YAML, para repetir corridas |

## D7. Despliegue en la PC de la U por ZeroTier

### Topología para el monolito

```text
Portátil (ZeroTier)                          PC de la U 10.147.20.65 (ZeroTier)
┌───────────────────────────┐                ┌──────────────────────────────────────┐
│ Código y build (Gradle)   │── git push ───▶│ GitHub ◀── git pull (opcional)        │
│ monolito-base-all.jar     │── scp ────────▶│ ~/ami_miguel/app/                    │
│ simulador-ami-all.jar     │                │   java -jar monolito-base-all.jar    │
│ Navegador                 │── HTTP :8080 ─▶│     Ice tcp :9000   HTTP :8080       │
│ Simulador (pruebas)       │── Ice  :9000 ─▶│   PostgreSQL :5432 (solo localhost)  │
└───────────────────────────┘                └──────────────────────────────────────┘
```

### Carpetas en la U

| Ruta | Contenido |
|---|---|
| `~/ami_miguel/app/` | Jar, `config/`, `scripts/`, `sql/` |
| `~/ami_miguel/salida/` y las muestras ya extraídas | Datos de entrada del importador. **Verificar que siguen existiendo**; si se borraron, copiarlas desde `data/raw/muestra_ami/` del portátil con `scp` |
| `~/ami_miguel/pgdata/` | Datos de PostgreSQL si hay que levantarlo en espacio de usuario |
| `~/ami_miguel/resultados/` | CSV de métricas de cada corrida |
| `~/ami_miguel/logs/` y `~/ami_miguel/run/` | Logs y archivos PID |

Nada se escribe dentro de `dataset_anual_completo/` (Parte I, reglas duras).

### Paso 0: diagnóstico de la U (solo lectura)

Antes de escribir los scripts hay que saber qué ofrece la máquina. Guardar en `scripts/diagnostico-u.sh` y ejecutar allá:

```bash
java -version
which psql postgres pg_ctl initdb docker
docker ps            # solo indica si la cuenta está en el grupo docker
nproc; free -g; df -h "$HOME"
ss -ltn              # puertos ya ocupados (5432, 9000, 8080)
uptime               # carga de otros usuarios
```

| Resultado | Qué hacer |
|---|---|
| Java 21 presente | Usarlo |
| Sin Java 21 | JDK portátil (tarball de Temurin 21) en `~/ami_miguel/tools/jdk`, igual que se hizo con DuckDB |
| PostgreSQL corriendo y con cuenta disponible | Usarlo con bases `ami_monolito` (y luego `ami_series`, `ami_cod`) |
| Binarios de PostgreSQL pero sin servidor | `initdb -D ~/ami_miguel/pgdata` y `pg_ctl -D ... -o "-p 5432 -k ~/ami_miguel/run" start`, en espacio de usuario |
| Docker usable sin `sudo` | `docker run postgres:16` con volumen en `~/ami_miguel/pgdata` |
| Nada de lo anterior | Binarios portátiles de PostgreSQL 16 en `~/ami_miguel/tools/` (sin instalar en el sistema). Decidir con el equipo; pendiente P1 |

### Paso a paso de un despliegue

1. En el portátil: `cd src/monolito-base && ./gradlew test shadowJar`.
2. `scripts/desplegar.sh`: copia jar, `config/`, `sql/` y `scripts/` a `swarch@10.147.20.65:~/ami_miguel/app/` con `scp` o `rsync`.
3. En la U: `scripts/importar.sh <muestra>` (una vez por muestra; con `nohup` y log, porque la carga anual tarda).
4. En la U: `scripts/iniciar.sh` levanta el servidor con `nohup`, guarda el PID en `run/monolito.pid` y el log en `logs/`.
5. Desde el portátil: `nc -vz 10.147.20.65 9000` y `nc -vz 10.147.20.65 8080`. Si no conectan, hay firewall en la U y no se puede abrir sin `sudo`: en ese caso el simulador se corre en la misma U y la consola se ve con un túnel SSH (`ssh -L 8080:localhost:8080 swarch@10.147.20.65`).
6. Abrir `http://10.147.20.65:8080` (o `http://localhost:8080` con el túnel).
7. `scripts/detener.sh` usa el PID; nunca `pkill java`, porque la máquina es compartida.

### Condiciones de las pruebas experimentales

- El enunciado pide **las mismas condiciones de hardware y red** para ambas implementaciones. Lo que se haga con el monolito se repite igual con la distribuida.
- ZeroTier agrega latencia y variación. Medirla con `ping -c 100` antes de cada sesión y registrarla. Para las corridas finales es preferible que el simulador corra en otra PC de la U de la misma red local, o en la misma PC con la limitación documentada.
- La máquina es compartida: registrar `uptime` antes y después de cada corrida y descartar corridas con carga ajena alta.
- Cada escenario se repite al menos 3 veces; se reportan media y desviación.

## D8. Plan de acción por fases

El orden empieza por los datos y la analítica porque no dependen del simulador ni de la red, y son la forma más rápida de comprobar que el modelo está bien entendido. La ingesta en tiempo real va después.

El estado de cada fase está en D13.

| Fase | Trabajo | Entregable | Criterio de aceptación |
|---|---|---|---|
| **F0. Preparación** | Rama `feat/monolito-base`. Wrapper de Gradle. `src/contrato/AMI.ice`. Esqueleto del módulo con `Aplicacion` y lectura del YAML. Ejecutar el diagnóstico de la U | Proyecto que compila y genera el jar; informe del diagnóstico en este archivo | `./gradlew build` pasa; el jar arranca e imprime la configuración; se sabe con qué Java y qué PostgreSQL se cuenta en la U |
| **F1. Dominio y mapeos** | Clases de `dominio`, `MapeoEventosDataset`, `TraductorDatagrama`, `ValidadorDatagrama` | Paquetes `dominio`, `importacion`, `ingesta` (sin red) | Pruebas unitarias: los 3 códigos del dataset mapean bien, un código desconocido se rechaza, `MACRO-` se reconoce, la zona horaria convierte bien |
| **F2. Persistencia e importación** | `esquema-monolito.sql`, repositorios, `ImportadorDatosPiloto` con DuckDB + `COPY` | Subcomando `importar` | Con `dev_200k`: 200.000 filas. Con la muestra anual: 151.372.800 filas, 1.051.200 por identificador, 16.819.200 de macromedidores y 134.553.600 de clientes (tabla de comprobaciones de la Parte I). Se anota el tiempo de carga |
| **F3. Balance secuencial y validación** | `CalculadorBalanceSecuencial`, estrategias de clasificación, `ValidadorContraReferencia`. Ejecutar la consulta de la hipótesis `TAMPER_ALARM` (Parte I) | Subcomandos `balance` y `validar` | Enero con los 80 transformadores: diferencia ≤ 0.01 % en los 80 casos y clasificación igual a la referencia. Muestra anual: 192 filas, todas dentro de la tolerancia. Tiempo total y recursos registrados |
| **F4. Ingesta síncrona por Ice** | `RecepcionDatagramasI`, `EstadoRed`, alarmas, `RegistroMetricas` | Subcomando `servir` con Ice en `:9000` | Un cliente de prueba envía un datagrama → queda en `lectura_tiempo_real`, cambia `estado_transformador` y recibe `Aceptado`. El mismo datagrama otra vez → `Duplicado`. Un `LastGasp` → alarma abierta. Medidor inexistente → `Rechazado` |
| **F5. Simulador mínimo** | `src/simulador-ami` con modos `nominal` y `rafaga` | Jar del simulador | 128 medidores + 16 macromedidores durante 60 s contra el monolito; el CSV de métricas cuadra con lo que registró el servidor |
| **F6. Consola por polling** | `ServidorConsola`, endpoints JSON, página HTML | Consola en `:8080` | Con el simulador corriendo, la consola muestra el cambio de estado y la alarma en menos de `polling_ms` + 1 s, filtrando por zona |
| **F7. Despliegue en la U y corrida piloto** | Scripts `desplegar`, `importar`, `iniciar`, `detener`, `correr-experimento` | Monolito funcionando en la U, con el simulador por ZeroTier | Arranque desde cero siguiendo solo el `README.md` del módulo. Primera tabla de resultados: carga nominal, ráfaga y balance anual |
| **F8. Corrección de documentación** | Resolver las inconsistencias de D9 | `README.md`, `src/README.md`, READMEs y YAML de cada módulo | Ningún documento contradice el Deployment de 5 nodos |
| **F9. Arquitectura distribuida** | Los 5 nodos del PDF `Deployment proyecto.pdf` (ver D14) | `src/arquitectura-distribuida`, `docs/CAMBIOS_AL_DEPLOYMENT.md` y `docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md` | El simulador y `AMI.ice` no cambian; balance 192/192 y mismo tráfico contra los dos destinos |

### Escenarios experimentales previstos (se definen en detalle en F7)

| Escenario | Variable | Métricas |
|---|---|---|
| Carga nominal | 144 medidores, 1 datagrama cada 30 s acelerado al ritmo configurado | Latencia, throughput, success rate |
| Ráfagas | 100, 500, 1.000 y 5.000 datagramas por segundo durante 60 s | Latencia p95/p99, missing rate |
| Eventos críticos | N `LastGasp` y `Tamper` forzados durante una ráfaga | Entregados vs. enviados, tiempo hasta verlos en la consola |
| Fallo inducido | Detener el proceso (o la base de datos) durante 10 s en plena carga | Datagramas perdidos y tiempo de recuperación |
| Análisis anual | Muestra anual de 16 transformadores (y mes completo de 80) | Tiempo total, CPU, memoria, filas por segundo |

## D9. Inconsistencias detectadas en la documentación actual

**Estado (2026-11-20):** I1 a I9 están corregidas. Además, el Deployment vigente es `docs/diagramas/deployment/Deployment proyecto.pdf` (puertos SSL 10443 y TCP 10100, 10200 y 10300, IceStorm bajo IceBox). `CAMBIOS_DEPLOYMENT_PROYECTO_FINAL.md` describe una versión anterior (puertos 9000, 10000 y 10001) y quedó marcado como obsoleto. Donde esta tabla dice `:10000` o `:10001`, leer los puertos del PDF.

Se corrigen en la fase F8, pero cualquier agente debe conocerlas para no construir sobre lo que está mal.

| # | Dónde | Qué dice | Qué dice el Deployment de 5 nodos (`CAMBIOS_DEPLOYMENT_PROYECTO_FINAL.md`) | Corrección |
|---|---|---|---|---|
| I1 | `README.md` (Tecnologías, Requisitos, Arquitectura, Puesta en marcha) | Broker AMQP (RabbitMQ o ActiveMQ Artemis), puerto 5672 | Broker como patrón sobre ZeroC Ice, sin AMQP | Cambiar a ZeroC Ice 3.7.10 y quitar AMQP |
| I2 | `README.md` y `src/arquitectura-distribuida/README.md` | Maestro-trabajadores, `TrabajadorBalance`, puerto 7000 | Fork/Join dentro del nodo Analítica anual, Ice en `:10001` | Reemplazar por Fork/Join |
| I3 | `src/README.md` (Puertos) | 5672, 7000, 443 | Ice `:9000`, `:10000`, `:10001`; HTTPS/WSS; JDBC `:5432` | Rehacer la tabla. Usar 8443 en vez de 443 en la U (sin `sudo`) |
| I4 | `src/monolito-base/README.md` y `application.yaml` | Ingesta por "TCP" con `conexiones_simultaneas` | Ice `tcp :9000` | Configurar el adaptador Ice y su pool |
| I5 | `src/arquitectura-distribuida/config/arquitectura.yaml` | `broker.url: amqp://...`, trabajadores en 7001–7004, zonas `zona-norte`, `zona-sur`, ... | Ice; Fork/Join; zonas reales | Rehacer el YAML. Las zonas salen de `circuitos.csv` (Comunas 2, 22, 3 y 8) |
| I6 | `README.md` vs. `CAMBIOS_DEPLOYMENT_PROYECTO_FINAL.md` (9.3) | Clave de idempotencia `(meter_id, timestamp)` vs. `meter_id + timestamp + event_code` | — | Unificar en `(meter_id, timestamp)` para lecturas; para alarmas, `(meter_id, timestamp, event_code)` |
| I7 | `src/simulador-ami/config/simulacion.yaml` | 100 medidores, 10 macromedidores, 5 terminales genéricos | — | Leer la topología real de la muestra (128 + 16, o 640 + 80) |
| I8 | `README.md`, "Dataset y cálculo de pérdidas" | "El valor inicial propuesto es 8 % y se ajusta con el dataset real" | — | Ya está validado: cualquier umbral entre 3.64 % y 16.71 % reproduce la referencia (Parte I) |
| I9 | `README.md`, Estado del proyecto | Arquitectura con RabbitMQ en el esquema de texto | Diagrama de 5 nodos | Actualizar el esquema y la tabla de patrones (agregar Producer-Consumer, Thread pool y Fork/Join; quitar maestro-trabajadores) |

## D10. Decisiones pendientes

| # | Pendiente | Cómo se resuelve | Bloquea |
|---|---|---|---|
| P1 | Qué PostgreSQL usar en la U | **Resuelto (2026-11-27):** clúster propio con los binarios de `/usr/lib/postgresql/16/bin`, en `~/ami_miguel/pgdata`, **puerto 5440**. El 5432 y el 5433 los ocupan PostgreSQL de otros equipos; no tocarlos. Las variables están en `~/ami_miguel/entorno.sh` | — |
| P2 | Si `~/ami_miguel/salida/` y las muestras siguen en la U | **Resuelto (2026-11-27): siguen en `~/ami_miguel/salida/`** con todos los conteos de la Parte I verificados. Solo si faltaran, `scripts/preparar-muestras.sh` las regenera en esa misma carpeta | — |
| P3 | Tamaño del pool de hilos de Ice en el monolito | **Resuelto: 1** (`Ice.ThreadPool.Server.Size` en `application.yaml`). Se documenta como amenaza a la validez; se puede subir para un análisis de sensibilidad | — |
| P4 | Hipótesis `TAMPER_ALARM` → `ALTO RIESGO` | **Resuelto: refutada.** Estrategia por defecto `umbral` (Parte I, "Hallazgos sobre la clasificación") | — |
| P5 | Cómo envía la terminal de campo sus reportes | Operación `reportarEventoCampo` aparte o datagrama `Tamper` con el `meter_id` afectado | Simulador completo (no bloquea el monolito) |
| P6 | Si hay una segunda PC en la U para correr el simulador | Preguntar al profesor | Calidad de las mediciones de F7 |
| P7 | Si el broker de la distribuida usa IceStorm o un `BusEventosAMI` propio sobre Ice | **Resuelto:** el PDF pone IceStorm bajo IceBox en el nodo 2, así que el broker es IceStorm real (avisos de estado, sin garantía de entrega) y la durabilidad la da un servicio propio `MessageQueue` con diario en disco y fsync | — |
| P9 | Si IceStorm (C++) existe en las PC de la U | **Resuelto (2026-11-27):** la `205m05` tiene las librerías de Ice 3.7.10 pero no `icebox` ni el servicio IceStorm. `scripts/icestorm.sh instalar` los baja con `apt-get download` a `~/ami_miguel/tools/ice`, sin `sudo`; probado con un tópico creado y borrado desde el portátil por ZeroTier | — |
| P10 | `PersistirDatagramasEmisor` (nodo 1 del PDF) | **Resuelto: implementado** en el simulador solo para los críticos (`fiabilidad.persistir_criticos`), un diario por destino, reenvío al arrancar o con `--reenviar`; igual para los dos destinos. Probado en ambos con `kill -9` al servidor y al simulador: 16 de 16 pendientes recuperados | — |
| P8 | Volumen del análisis anual en la U | **Medido: la muestra anual ocupa 11 GB** en `lectura_historica` (sin índices). Verificar el espacio libre en la U con el diagnóstico | F7 con la muestra anual |

## D11. Riesgos

| Riesgo | Efecto | Mitigación |
|---|---|---|
| No hay PostgreSQL utilizable sin `sudo` | No se puede desplegar en la U | Las alternativas de D7 en orden; el código no depende de cómo se levantó el servidor |
| Firewall en la U bloquea 9000 u 8080 | El simulador desde el portátil no conecta | Túnel SSH y simulador en la misma red de la U |
| La carga de 151 millones de filas tarda horas o llena el disco | Retraso en F2 y F3 | Avanzar con `dev_200k` y con un mes de la muestra anual; `COPY` y el índice después de la carga; medir el espacio antes |
| El plugin de Ice no funciona con Gradle 8.12 | No compila el contrato | Tarea `Exec` con `slice2java` (D2) |
| ZeroTier introduce variación en las latencias | Resultados ruidosos | Medir el RTT base, repetir corridas y correr el simulador en la red de la U cuando sea posible |
| Máquina compartida con carga ajena | Mediciones no comparables | Registrar `uptime`, repetir y descartar corridas contaminadas |
| La sustentación en vivo falla por pasos manuales | Penaliza el 35 % de implementación | Scripts de arranque probados desde cero antes de la fecha |

## D12. Convenciones de código

- Java 21, Gradle 8.12 con wrapper, paquete `co.edu.icesi.ami.<modulo>` (`monolito`, `distribuida`, `simulador`).
- Nombres de clases, métodos, variables, logs y comentarios en español, sin emojis; los nombres de los campos R12 se mantienen como en el contrato (`meterId`, `voltageRms`, ...).
- Los nombres de los componentes del Deployment se usan tal cual cuando existe el equivalente (`IRecepcionDatagramas`, `ImportadorDatosPiloto`, `CalculadorBalanceEnergetico` en la distribuida), para que el código se rastree al diagrama.
- Nada de valores fijos: puertos, rutas, umbrales y tamaños de pool vienen del YAML.
- Cada fase termina con sus pruebas pasando y con este archivo actualizado (decisiones, cifras medidas y pendientes resueltos).
- Commits por fase, por ejemplo `Feat(Monolito): importador de telemetria con COPY` o `Feat(Contrato): define IRecepcionDatagramas en Slice`.

## D13. Estado de la implementación del monolito (2026-11-16)

Rama `feat/monolito-base`. Todo se probó en el portátil (16 núcleos, 15 GB de RAM, PostgreSQL 17 de usuario en el puerto 5433).

| Fase | Estado | Evidencia |
|---|---|---|
| F0. Preparación | Hecha. Diagnóstico de la U corrido el 2026-11-27 (ver "Máquina de la U") | `src/settings.gradle`, `src/build.gradle`, `src/contrato/AMI.ice` |
| F1. Dominio y mapeos | Hecha | 24 pruebas unitarias del monolito |
| F2. Persistencia e importación | Hecha | Conteos exactos en las tres muestras (tabla de abajo) |
| F3. Balance y validación | Hecha | Enero 80/80 y año de 16 transformadores 192/192 |
| F4. Ingesta Ice síncrona | Hecha | Aceptado, Duplicado y Rechazado comprobados con un cliente Ice en Python |
| F5. Simulador mínimo | Hecho, sin terminales de campo (P5) | 6 pruebas unitarias; corridas nominal, ráfaga y con fallo inducido |
| F6. Consola por polling | Hecha | `GET /api/zonas`, `/api/estado`, `/api/alarmas`, `/api/balance`, `/api/metricas`; ciclo de alarmas por `POST` |
| F7. Despliegue en la U | Hecho el 2026-11-27 por ZeroTier: importación, balance, validación 192/192, servidor y simulador corriendo en `205m05`. Protocolo experimental completo con 3 repeticiones | `src/monolito-base/DESPLIEGUE.md`; `docs/experimentos/monolito-20261127/`; tabla "Resultados medidos en la U" |
| F8. Documentación | Hecha: I1 a I9 corregidas | `README.md`, `src/README.md`, READMEs y YAML de los módulos |
| F9. Distribuida | Hecha y desplegada en la U el 2026-11-27 (D14); falta el protocolo experimental | `src/arquitectura-distribuida`, 72 pruebas entre los tres módulos |

### Máquina de la U (`205m05`, diagnóstico del 2026-11-27)

| Recurso | Valor | Consecuencia |
|---|---|---|
| CPU y memoria | 8 núcleos, 31 GB de RAM | Suficiente para ambas implementaciones |
| Disco | HGST HTS721010 de 7200 rpm, mecánico (`ROTA=1`), 699 GB libres | Cada `COMMIT` cuesta unos 8,5 ms: limita la ingesta síncrona del monolito |
| Java | 17 en el sistema; Temurin 21 portátil en `~/ami_miguel/tools/jdk` | Los scripts lo detectan solos (`comun.sh`) |
| PostgreSQL | Otros equipos en 5432 y 5433; el nuestro en 5440 | `~/ami_miguel/entorno.sh`, cargado por `comun.sh` |
| Cuenta `swarch` | Compartida por varios equipos (`ami_equipo_tmg`, `pg_equipo_tmg`, ...) | No salir de `~/ami_miguel`; nunca `pkill` |
| Acceso | ZeroTier, red `Icesi-IAsLab2`, `ssh swarch@10.147.20.65` | Llave SSH del portátil de Danna (`portatil-danna-ami`) en `authorized_keys` |

### Resultados medidos en la U (protocolo completo, 2026-11-27)

`scripts/correr-experimento.sh --target monolith`, de 12:41 a 13:14, 3 repeticiones por escenario, carga de la máquina cerca de 1 antes de cada corrida y ninguna marcada `carga_alta`. Media ± desviación. Tablas, gráficas y detalle por corrida en `docs/experimentos/monolito-20261127/`.

| Escenario | Throughput real (dps) | p50 / p95 / p99 (ms) | Success rate | Críticos confirmados |
|---|---|---|---|---|
| Nominal (144 pedidos) | 104,4 ± 0,6 | 66,7 / 116,7 / 193,0 | 1,0 | 6 de 6 |
| Ráfaga de 100/s | 97,4 ± 0,4 | 59,1 / 116,6 / 169,2 | 1,0 | 6 de 6 |
| Ráfaga de 500/s | 106,2 ± 1,8 | 66,7 / 116,7 / 164,0 | 1,0 | 6 de 6 |
| Ráfaga de 1.000/s | 103,8 ± 3,2 | 66,7 / 116,9 / 183,3 | 1,0 | 6 de 6 |
| Ráfaga de 5.000/s | 105,7 ± 1,9 | 66,7 / 116,6 / 174,8 | 1,0 | 6 de 6 |
| Críticos forzados (500/s, 50 + 50) | 105,4 ± 0,7 | 66,7 / 116,6 / 183,3 | 1,0 | 312 de 312 |
| Fallo inducido (500/s, corte de 10 s) | 86,9 ± 2,1 | 66,7 / 113,7 / 213,8 | 0,58 (missing 0,42) | 59 de 68 |

| Medición | Resultado |
|---|---|
| Balance secuencial de la muestra anual | 177,1 ± 2,0 s (854.680 filas/s); CPU 14,6 % de la máquina, pico 26,7 % |
| Importación de la muestra anual | 151.372.800 filas en 493 s, 0 rechazadas; 1.051.200 filas por identificador en los 144 |
| Validación anual | 192/192; diferencia máxima 0,00182 % en inyectada y 0,00129 % en registrada; 42 transformador-mes críticos |
| Tiempo de procesamiento en el servidor | 8,5 ms de promedio por datagrama. No se ajusta `synchronous_commit`, porque falsearía la línea base |

Interpretación:

- **Techo de unos 105 dps**, se pidan 100 o 5.000: el ACK espera el `COMMIT` con un solo hilo de Ice.
- **Latencia cuantizada por el disco.** El disco gira a 7.200 rpm (una vuelta = 8,33 ms) y cada `COMMIT` espera una vuelta. Con los 8 hilos del simulador en cola, p50 = 8 × 8,33 = 66,7 ms y p95 = 14 vueltas = 116,7 ms, con desviación cero entre repeticiones.
- **Success rate de 1,0 en ráfagas no significa que aguante**: el simulador espera el ACK antes de enviar más, así que la saturación se lee en el throughput y la latencia.
- **Un corte de 10 s pierde 9 de 68 críticos**: los reintentos del emisor (5, con espera de hasta 5 s) no cubren el corte. Es el contraste directo con la cola durable de la distribuida.

### Resultados medidos en el portátil (referencia, no son los del informe)

Los resultados del informe deben salir de la U, con las dos implementaciones en las mismas condiciones.

| Medición | Resultado |
|---|---|
| Importación de enero (64.281.600 filas, Parquet → `COPY`) | 120 s; 89.280 filas por identificador en los 720 |
| Importación de la muestra anual (151.372.800 filas) | 273 s; 1.051.200 filas por identificador en los 144; 16.819.200 de macromedidores y 134.553.600 de clientes; eventos: 151.365.075 NORMAL, 7.680 VOLTAGE_DIP, 45 TAMPER |
| Balance secuencial de enero | 48,4 s (1,33 millones de filas/s) |
| Balance secuencial de la muestra anual | 113,9 s (1,33 millones de filas/s); 42 transformador-mes críticos, 35 circuito-mes críticos |
| Validación enero | 80/80; diferencia máxima 0,0018 % en inyectada y 0,0013 % en registrada |
| Validación anual | 192/192; diferencia máxima 0,0018 % en inyectada y 0,0013 % en registrada |
| Ingesta nominal (144 dispositivos, 144 datagramas/s, 15 s) | 2.160/2.160 confirmados, p50 3,1 ms, p99 11,7 ms |
| Ráfaga a 3.000 datagramas/s (8 hilos, lote 1, 15 s) | Throughput real 2.709/s (techo del monolito con un hilo de Ice), success rate 1,0, p50 2,8 ms, p99 4,2 ms |
| Fallo inducido (servidor detenido unos 3 s en una ráfaga de 500/s) | Missing rate 12,7 % (1.199 normales perdidos); 45 de 45 críticos confirmados gracias a los reintentos |

### Lo que se aprendió al implementar

| Trampa | Qué pasa | Qué hacer |
|---|---|---|
| El wrapper de Gradle no descarga en esta red | `services.gradle.org` redirige a un host que no responde | Usar el Gradle 8.12 instalado (`gradle ...`); el wrapper queda para quien tenga acceso |
| `/usr/bin/time` no está instalado | `time -v` no sirve para medir memoria del balance | El comando `balance` registra memoria y núcleos en `resultados/balance.csv` |
| DuckDB JDBC sin `jdbc_stream_results=true` | Materializa todo el resultado antes de entregar la primera fila (151 millones de filas en memoria) | Ya está en `ImportadorDatosPiloto` |
| El dataset no trae zona horaria | Un `timestamp` interpretado en UTC mueve las lecturas del borde de mes y rompe el balance | Las sesiones JDBC fijan `TimeZone = 'America/Bogota'`; `COPY` y `EXTRACT(MONTH ...)` usan esa zona |
| `new EnumMap<>(mapa)` con un mapa vacío | Lanza `IllegalArgumentException` | `new EnumMap<>(Clase.class)` y luego `putAll` |
| Un gancho de apagado que no espera | Con `kill` se pierden las últimas filas de las métricas | El gancho espera a que `servir` cierre todo (`CountDownLatch`) |
| `initdb --auth=trust` | En una máquina compartida cualquier usuario entra por TCP a localhost | `--auth-local=trust --auth-host=scram-sha-256` y socket en carpeta `chmod 700` |
| `tar -tzf ... \| head -1` con `set -o pipefail` | `tar` recibe SIGPIPE y el script muere (código 141) | Leer la primera línea con `awk 'NR == 1'`, que consume toda la entrada |
| PostgreSQL desempaquetado de `.deb` | Le pueden faltar `libicu74`, `libxml2` o `libreadline8t64` | `postgres-usuario.sh instalar` detecta con `ldd` lo que falta y lo baja con `apt-get download` |
| Máquina sin `tzdata` | PostgreSQL rechaza `TimeZone = 'America/Bogota'` y la importación falla | `diagnostico-u.sh` lo revisa; un Ubuntu de escritorio lo trae |
| Proceso huérfano en un contenedor | Queda zombie y `kill -0` lo ve vivo | `detener.sh` trata un zombie como terminado |
| Asumir que el puerto 5432 o el 5433 está libre en la U | Están ocupados por otros equipos; `pg_ctl` falla con `Address already in use` | Revisar con `ss -ltn`, elegir un puerto libre y guardarlo en `~/ami_miguel/entorno.sh` |
| Reiniciar el servidor tras el fallo inducido con el simulador en la misma PC | En `205m05` los puertos efímeros empiezan en 9000 (`ip_local_port_range` = 9000–65000). El simulador, reintentando contra `localhost:9000` con el monolito caído, termina saliendo del puerto 9000 y se conecta consigo mismo; el monolito no puede volver a abrir el puerto (`Address already in use`) | `iniciar.sh` del monolito e `iniciar_nodo` de la distribuida reintentan hasta `AMI_ESPERA_PUERTO_S` (90 s); `correr-experimento.sh` marca `error` la corrida de fallo cuyo destino no volvió a arrancar |
| Temporizador del fallo inducido arrancado antes de la espera de calma | Si la máquina estaba cargada, el corte caía antes de empezar el simulador, `asegurar_destino` levantaba el destino y la corrida se medía sin corte: missing 0 falso (toda la distribuida en 1 PC del 2026-11-27 y dos corridas del monolito `160509`) | El corte arranca con el simulador (`ANTES_DE_SIMULAR`); la corrida cuyo corte no cae dentro se marca `corte_fuera`, y `faltantes-experimento.sh` y `analizar_experimentos.py` la excluyen |
| Repetir una corrida del simulador con timestamps simulados | Todo llega como `Duplicado` por la clave `(meter_id, timestamp)` | El simulador usa la hora real de envío, creciente por dispositivo |

### Siguiente paso

1. ~~Desplegar la distribuida en la U~~. Hecho el 2026-11-27 (D14, "Despliegue en la U"). Falta P6.
2. **Agregar a `correr-experimento.sh` un escenario de concurrencia** (la misma ráfaga con 8, 32 y 64 hilos del simulador, `--hilos`) y **repetir la corrida completa del monolito** con el simulador nuevo (persistencia de críticos) más ese escenario. La corrida de `docs/experimentos/monolito-20261127/` usó el simulador anterior, así que no es comparable con la distribuida. Ver "Hallazgo de concurrencia" en D14.
3. Correr el mismo protocolo contra la distribuida: `src/simulador-ami/scripts/correr-experimento.sh --target distributed --endpoint "IRecepcionDatagramas:tcp -h localhost -p 10100"` con `AMI_EXP_INICIAR`, `AMI_EXP_DETENER` y `AMI_EXP_BALANCE`. `src/arquitectura-distribuida/scripts/correr-experimento.sh` es una versión anterior sin fallo inducido, críticos forzados ni control de carga; usar la del simulador para que las dos implementaciones se midan igual.
4. Comparar con `analizar_experimentos.py <carpeta-monolith> <carpeta-distributed>` y versionar el análisis en `docs/experimentos/`.
5. Corregir el Deployment según `docs/CAMBIOS_AL_DEPLOYMENT.md`.
6. Avisar a Miguel: `PersistirDatagramasEmisorTest` falla en Windows (4 pruebas) porque `PersistirDatagramasEmisor.java:112` abre la carpeta con `FileChannel` para hacer fsync; Linux lo permite y Windows no. Basta con ignorar ese error en Windows.

---

## D14. Arquitectura distribuida (2026-11-20)

Implementación de los 5 nodos del PDF en `src/arquitectura-distribuida` (paquete `co.edu.icesi.ami.distribuida`). Contrato interno en `src/contrato/AMIDistribuida.ice`; el monolito y el simulador solo compilan `AMI.ice`. Documentación: `src/arquitectura-distribuida/README.md` (nodos, patrones, flujo), `docs/CAMBIOS_AL_DEPLOYMENT.md` (lo que no está en el diagrama) y `docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md` (despliegue, pruebas y experimentos).

### Decisiones

| # | Decisión | Justificación |
|---|---|---|
| 1 | IceStorm real bajo IceBox como Broker; `MessageQueue` propio con diario en disco para la durabilidad | El PDF lo dibuja así; IceStorm no tiene colas durables (P7) |
| 2 | ACK al productor después del fsync (confirmación en grupo, el fsync fuera del candado) | "Lo confirmado nunca se pierde" sin un fsync por mensaje |
| 3 | `IngestWorker` consumidores competitivos: persisten, procesan, confirman; los críticos primero; plazo, reintentos y cola de muertos | Reliable Messaging y Competing Consumer |
| 4 | `ProcesadorEventos` guarda estado y alarmas y publica en IceStorm; `NotificadorEstados` resincroniza con la base cada 30 s | Los avisos de IceStorm no garantizan entrega ni orden (el contador de lecturas solo avanza) |
| 5 | Balance en Java con Fork/Join (mes × bloque de transformadores), `LectorDataSet` por JDBC en la JVM del nodo 4, `max_parallel_workers_per_gather = 0` | Mismo cálculo que el monolito: la única variable es la arquitectura |
| 6 | Gateway por SSL con CA propia (`scripts/generar-certificados.sh`) | IceSSL exige que el certificado del servidor se encadene a un ancla de confianza; un autofirmado de hoja no sirve |
| 7 | Dashboard como cliente Java con callback bidireccional y página local (127.0.0.1:8081) | Observer real: el servidor empuja; la página solo lee la copia local |
| 8 | Configuración en `arquitectura.yaml` con sobrescritura `AMI_<RUTA>` | Cada PC de la U cambia hosts sin editar archivos |
| 10 | Balance sobre `AlmacenColumnar` (copia derivada, mapeada en memoria) con una tarea Fork/Join por (mes, medidor); se recorren todas las lecturas, sin agregados precalculados | El tiempo estaba en traer 151 millones de filas por JDBC. PostgreSQL sigue siendo la fuente de verdad y la alternativa (`analitica.fuente`). Declarar en el informe que la mayor parte de la mejora es del formato |
| 11 | Diario preasignado con CRC32C, `prefetch` 2000 y un worker dedicado a críticos | Menor latencia de `fsync` y 5 veces más persistencia (`docs/RENDIMIENTO.md`) |
| 9 | `GestorAutenticacion` consulta las cuentas en `IConfigStore` (`buscarCuenta`); el nodo 3 las sincroniza del YAML (`almacenamiento.usuarios`) a `ami_cod` con huella PBKDF2 | Es la relación dibujada en el Deployment |

### Despliegue en la U (`205m05`, 2026-11-27)

Variante A de `docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md` (todo en una PC), con `scripts/desplegar.sh` desde el portátil. Queda corriendo: IceStorm y los nodos 2, 3, 4 y 5 (PID en `~/ami_miguel/run`); el monolito está detenido. Para levantarlo de nuevo: `cd ~/ami_miguel/app/arquitectura-distribuida && scripts/iniciar-todo.sh`; para bajarlo, `scripts/detener-todo.sh`.

| Paso | Resultado |
|---|---|
| IceStorm | `scripts/icestorm.sh instalar` (sin `sudo`, en `~/ami_miguel/tools/ice`). El nodo 2 publica y el nodo 5 queda suscrito a `estados-red` |
| PostgreSQL | El mismo clúster del monolito, puerto 5440; las URL de `ami_cod` y `ami_series` están en `~/ami_miguel/entorno.sh` |
| Certificados SSL | `generar-certificados.sh 10.147.20.65`, en `~/ami_miguel/certificados` |
| Importación de la muestra anual | 151.372.800 filas en 451 s, 0 rechazadas; 1.051.200 por identificador en los 144; 16.819.200 de macromedidores y 134.553.600 de clientes |
| Almacén columnar | 78 s, 1,3 GB en `~/ami_miguel/datos/columnar` |
| Puertos escuchando | 10100, 10101, 10102, 10200, 10300, 10400 y 10443 |
| Balance anual (corrida 1, fuente columnar, paralelismo 8) | **0,52 s**, 42 transformador-mes críticos. No incluye los 78 s del almacén columnar: decirlo en el informe |
| Validación | 192/192; diferencia máxima 0,00182 % en inyectada y 0,00129 % en registrada |
| Ingesta con críticos forzados (ráfaga de 1.000/s, 15 s) | 21 de 21 críticos confirmados, success rate 1,0, sin perdidos |

### Hallazgo de concurrencia (2026-11-27, U)

Ráfaga pedida de 5.000/s durante 15 s contra la distribuida, cambiando solo `--hilos` del simulador:

| Hilos del simulador | Throughput (dps) | p50 (ms) | p95 (ms) |
|---|---|---|---|
| 8 (el valor del protocolo) | 142 | 50 | 85 |
| 32 | 531 | 51 | 95 |
| 64 | 555 | 112 | 158 |

Cada hilo del simulador espera su ACK antes de enviar el siguiente, así que con 8 hilos nunca hay más de 8 mensajes en vuelo. La cola durable confirma en grupo (un fsync para todos los pendientes), pero con 8 el disco mecánico limita igual que al monolito y las dos implementaciones dan cifras parecidas. Con 32 hilos la distribuida casi cuadruplica el throughput. El monolito, con un solo hilo de Ice, no aprovecha esa concurrencia; **falta medirlo** con 32 y 64 hilos para confirmarlo. Sin este escenario, las gráficas mostrarían dos líneas casi iguales y la conclusión sería engañosa.

### Resultados medidos en el portátil (referencia, no son los del informe)

| Medición | Resultado |
|---|---|
| Importación de la muestra anual a tablas particionadas por mes | 151.372.800 filas en 311 s; 1.051.200 por identificador en los 144; 16.819.200 de macromedidores y 134.553.600 de clientes |
| Balance anual (nodo en servicio, columnar, 8 hilos) | 0,06 s; leyendo de PostgreSQL 14 a 16 s; monolito 113,9 s (`docs/RENDIMIENTO.md`) |
| Validación anual | 192/192; diferencia máxima 0,0018 % en inyectada y 0,0013 % en registrada; 42 transformador-mes críticos |
| Ingesta, cola en disco | ACK p50 449 us a 2.000/s; unas 259.000 lecturas/s guardadas y procesadas con lotes de 100 |
| `kill -9` al nodo 2 en tres cargas | 0 confirmados perdidos; 845 de 845 críticos |
| Caché del proxy (indicadores) | 36,7 ms la primera, 2,9 ms la segunda |
| Observer | 536 avisos recibidos por un dashboard durante una ráfaga de 200/s por 4 s, sin consultar al servidor |

Las cifras de latencia no son comparables 1 a 1 con el monolito (ACK tras `COMMIT` de PostgreSQL frente a ACK tras fsync): la comparación válida es con el mismo guion y la misma PC en la U.

### Verificación de flujos (2026-11-27, portátil)

Probado de punta a punta: balance y validación 192/192 (por comando y por el gateway con `ADMIN`); monolito con enero 80/80; ráfaga de 1.000/s sin pérdidas; fallo inducido del nodo 2 (6.850 confirmados = 6.850 en la base, 25/25 críticos); `IngestWorker` en proceso aparte; `iniciar-todo.sh` y `detener-todo.sh`; ciclo de alarmas y restricción de zonas desde el dashboard (200, 409, 403); rechazo por rol; terminal con guardar y reenviar; caché del proxy. No probado: nada en las PC de la U, ni el reparto en varias máquinas.

### Trampas aprendidas

| Trampa | Qué pasa | Qué hacer |
|---|---|---|
| Un servant de Ice no puede implementar dos interfaces Slice | `inherits unrelated defaults for _iceDispatch` | Un servant por interfaz (`comoObservador()`, `comoFeed()`, `stream()`) |
| `com.zeroc:icessl` no viene con `ice` | `PluginInitializationException: IceSSL.PluginFactory not found` | Dependencia `com.zeroc:icessl:3.7.10` |
| IceSSL: contraseñas | `IceSSL.KeystorePassword` abre el almacén y `IceSSL.Password` es la de la clave privada | Fijar las dos |
| Certificado autofirmado de hoja | `IceSSL: server did not supply a certificate` aunque el handshake complete (Ice exige una cadena verificable) | CA propia y certificado firmado por ella |
| Callback bidireccional | `NoEndpointException` al llamar al proxy recibido del cliente | `ice_fixed(current.con)` antes de usarlo |
| Reemplazar el jar con los nodos corriendo | `ClassNotFoundException` en un hilo de Ice y llamadas que se cuelgan | Detener los nodos antes de copiar el jar |
| `[["java:package:..."]]` en el Slice sin `Ice.Package.contrato` | Las excepciones del contrato llegan al cliente como `UnknownUserException` | `ArranqueIce` fija la propiedad; lo cubre `ExcepcionesRemotasTest` |
| Zonas de usuario escritas como "Comuna 2" | El dataset dice "Comuna 2 (Granada / Santa Mónica)" y el operador no veía nada | Coincidencia por nombre completo o corto (sin confundir 2 con 22) |
| Scripts que hacen `cd $AMI_HOME` | Rompen rutas relativas de `--origen` y de los certificados | `importar.sh` las vuelve absolutas y los certificados se generan en `$AMI_HOME` |
| `/tmp` es tmpfs | El `fsync` cuesta 0 y las latencias de la cola salen falsas (p50 114 us) | Medir con `AMI_HOME` en disco (`df -T`) |
| Primer `nextval` de una secuencia | Deja `last_value` en 1 igual que sin usar: una copia desactualizada parecía vigente | Leer `CASE WHEN is_called THEN last_value ELSE 0 END` |
| `AlreadySubscribed` al renovar en IceStorm | No es un error | Tratarlo como suscripción vigente |
| `TopicExists` y `InvalidSubscriber` | El compilador exige capturarlos o no | Captura exacta según la firma |
