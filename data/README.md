# Dataset — telemetría AMI de un año

El dataset completo está en la PC de la universidad, en:

```text
~/ingesoft_iv_proyecto_final_datos/dataset_anual_completo/
```

No se copia completo al repositorio. Se trabaja con una muestra representativa y el dataset original permanece en la PC de la universidad.

## Archivos originales

| Archivo | Tamaño | Contenido |
|---|---|---|
| `telemetria_ami_piloto.csv` | 47.3 GB | Lecturas de todos los medidores durante un año |
| `circuitos.csv` | 419 B | Circuitos de la red |
| `transformadores.csv` | 5.4 KB | Transformadores, macromedidor y circuito al que pertenecen |
| `medidores.csv` | 30 KB | Medidores y transformador al que pertenecen |
| `eventos_cuadrillas.csv` | 880 B | Eventos atendidos por cuadrillas |
| `balance_mensual_referencia.csv` | 88 KB | Balance mensual esperado por transformador |

## Esquema

### `telemetria_ami_piloto.csv`

| # | Columna | Ejemplo | Descripción |
|---|---|---|---|
| 1 | `meter_id` | `SM-0001` | Identificador del medidor o macromedidor |
| 2 | `transformer_id` | `T-101` | Transformador al que pertenece |
| 3 | `timestamp` | `2025-01-15 08:30:00` | Fecha y hora de la lectura |
| 4 | `voltaje_rms` | `118.4` | Tensión RMS en voltios |
| 5 | `potencia_activa_kw` | `0.42` | Potencia activa en kW |
| 6 | `energia_acumulada_kwh` | `12345.678` | Energía acumulada del medidor en kWh |
| 7 | `codigo_evento` | `NORMAL` | Código del evento de la lectura |

### `circuitos.csv`

`circuit_id, nombre, subestacion_id, zona, tension_nominal_kv`

### `transformadores.csv`

`transformer_id, circuit_id, macromedidor_id, capacidad_kva, latitud, longitud, barrio`

### `medidores.csv`

`meter_id, transformer_id, tipo_usuario, latitud, longitud, estrato`

### `balance_mensual_referencia.csv`

`mes, nombre_mes, circuit_id, transformer_id, energia_inyectada_kwh, energia_registrada_medidores_kwh, perdidas_totales_kwh, porcentaje_perdidas, clasificacion_analitica`

## Equivalencia con el contrato R12

| Contrato del proyecto | Columna del dataset |
|---|---|
| `meter_id` | `meter_id` |
| `transformer_id` | `transformer_id` |
| `timestamp` | `timestamp` |
| `voltage_rms` | `voltaje_rms` |
| `active_power` | `potencia_activa_kw` |
| `cumulative_kwh` | `energia_acumulada_kwh` |
| `event_code` | `codigo_evento` |

El código puede usar los nombres del contrato, pero el importador debe leer las columnas reales del dataset.

## Muestras de trabajo

| Muestra | Contenido | Uso | Tamaño aproximado |
|---|---|---|---|
| `mes_AAAA-MM` | Un mes completo, todos los medidores y transformadores | Validar el balance contra la referencia y probar el flujo completo | 300–800 MB |
| `anual_16_transformadores` | Dieciséis transformadores (los dos con más pérdidas y los dos con menos pérdidas de cada uno de los cuatro circuitos), los 12 meses | Análisis anual y pruebas de rendimiento | 800 MB–1.2 GB |
| `dev_200k` | 200 mil filas aleatorias de enero (semilla 42) | Desarrollo y depuración rápida | 2.9 MB |

La selección de dieciséis transformadores garantiza que la muestra incluya tanto casos normales como casos críticos, y conserva todos los medidores de cada transformador para que el balance sea válido.

La muestra anual queda así:

| Dato | Cantidad |
|---|---|
| Transformadores | 16 de 80 |
| Medidores (clientes) | 128 |
| Macromedidores | 16, uno por transformador |
| Identificadores distintos en la telemetría | 144 (128 + 16) |
| Filas | 151.372.800 (144 identificadores × 365 días × 2.880 lecturas) |

Los macromedidores aparecen en la telemetría con el prefijo `MACRO-`. Se excluyen al sumar la energía registrada por los clientes y se usan como energía inyectada, tal como indica el cálculo de pérdidas.

## Clasificación de la referencia

`balance_mensual_referencia.csv` solo usa dos categorías:

| Categoría | Filas | Rango de pérdidas |
|---|---|---|
| `NORMAL (Pérdidas técnicas operativas)` | 918 | 3.01 % – 3.64 % |
| `ALTO RIESGO (Pérdidas no técnicas / Fraude severo)` | 42 | 16.71 % – 25.24 % |

Son 960 filas en total (80 transformadores × 12 meses). Un mismo transformador puede alternar entre las dos categorías según el mes: los casos críticos (T-102, T-115, T-205, T-308, T-412) tienen meses normales y meses de alto riesgo.

## Dónde va cada muestra

| Ruta | ¿Se versiona? | Contenido |
|---|---|---|
| `data/raw/muestra_ami/` | No | Muestras grandes (mes y año) |
| `data/sample/` | Sí | Muestra pequeña de desarrollo |

## Cálculo de pérdidas

Para cada transformador `Tk` y cada mes:

```text
Pérdida mensual(Tk, mes) = E_macromedidor(Tk, mes) - suma de E_medidor(m, mes)
% Pérdidas(Tk, mes) = Pérdida mensual(Tk, mes) / E_macromedidor(Tk, mes) * 100
```

La energía mensual de cada medidor se obtiene con la diferencia de su energía acumulada entre el inicio y el final del mes.

## Validación

`balance_mensual_referencia.csv` contiene el resultado esperado por transformador y mes. Toda implementación debe reproducir esos valores (con una tolerancia mínima por los cortes de lectura en los extremos del mes) antes de considerarse correcta.

## Reglas de integridad

1. Todo `meter_id` de la telemetría debe existir en `medidores.csv`.
2. Todo `transformer_id` debe existir en `transformadores.csv` y pertenecer a un circuito.
3. Cada transformador tiene un macromedidor asociado.
4. Los eventos críticos del dataset deben mapearse a los del contrato del proyecto.
5. La telemetría original no se modifica: solo se lee.
