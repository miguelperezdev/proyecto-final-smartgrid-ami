# AGENTS.md

Contexto operativo para cualquier agente que trabaje en este repositorio. Leerlo completo antes de tocar los datos, el importador o los módulos de `src/`.

## Resumen del proyecto

Proyecto Final de Ingeniería de Software IV (Universidad Icesi, 2026-2). Se compara una implementación monolítica de línea base contra una arquitectura distribuida con patrones (broker, maestro-trabajadores, Observer, Proxy) sobre un mismo dominio: telemetría AMI y balance energético mensual de un año de mediciones.

Los detalles funcionales y de arquitectura están en `README.md`. El esquema del dataset está en `data/README.md`. Este archivo documenta **qué se hizo con el dataset real, qué se decidió y por qué**, para no repetir trabajo ni contradecir decisiones ya validadas con datos.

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
| Carpeta de trabajo usada para extraer | `swarch@10.147.20.65:~/ami_miguel/` (ya se puede borrar) |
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
- Hay 45 eventos `TAMPER_ALARM` en la muestra anual y 42 meses clasificados como alto riesgo. La coincidencia es demasiado alta para ser casual: **hipótesis pendiente de confirmar** de que la categoría depende de la alarma de manipulación y no solo del porcentaje. Consulta preparada para verificarlo:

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

1. Confirmar la hipótesis de `TAMPER_ALARM` como causa de la categoría `ALTO RIESGO`.
2. Escribir el importador del CSV y del Parquet al modelo del proyecto, con el mapeo de eventos de la tabla de arriba.
3. Implementar el balance mensual en el monolito y en la distribuida, y comprobar que ambos reproducen enero con tolerancia de 0.01 %.
4. Hacer configurable el umbral de clasificación (valor inicial 8 %) en los YAML de `src/*/config/`.
5. Medir tiempos de la versión distribuida sobre `anual_16_transformadores` para la comparación experimental del informe.
6. Incorporar las cifras de este documento al informe y al anexo de uso de IA.

## Convenciones de trabajo

- Commits en formato `Tipo(Alcance): descripción`, en español y sin emojis. Los que ya se usaron: `Chore`, `Docs`, `Datos`, `Refactor`.
- `main` se mantiene estable; el trabajo va en `feat/...`, `fix/...` o `docs/...`.
- Todo dato que se afirme en el informe debe poder rastrearse a un archivo del repositorio o a una consulta de este documento.
- Antes de dar por buena una extracción, verificar los conteos de la sección de muestras. Un Parquet a medias tiene el tamaño correcto a la vista pero menos filas.
