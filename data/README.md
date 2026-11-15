# Dataset — un año de mediciones AMI

El dataset histórico lo entregan los profesores: equivale a un año completo de operación de un sector piloto, con la topología de circuitos, transformadores con sus macromedidores y medidores inteligentes asociados.

## Organización

```text
data/
├── raw/       Dataset completo entregado por los profesores (NO se versiona)
└── sample/    Muestra pequeña versionada para poder correr y probar sin el dataset completo
```

`raw/` está excluido en `.gitignore`; `sample/` sí se versiona.

## Archivos esperados en `data/raw/`

El formato exacto se confirma al recibir el dataset. La estructura mínima que necesitan las dos implementaciones es:

| Archivo | Columnas mínimas | Uso |
|---|---|---|
| `circuitos.csv` | `circuito_id`, `nombre`, `zona` | Agregación por circuito `Cj` |
| `transformadores.csv` | `transformador_id`, `circuito_id`, `macromedidor_id`, `capacidad_kva` | Agrupación por `Tk` |
| `medidores.csv` | `medidor_id`, `transformador_id`, `tipo` | Universo de medidores de cada `Tk` |
| `lecturas_<año>.csv` | `medidor_id`, `timestamp`, `kwh` | Energía mensual por medidor |
| `macromediciones_<año>.csv` | `macromedidor_id`, `timestamp`, `kwh` | Energía mensual del transformador |

> Si los nombres o columnas difieren, se ajusta este documento y el importador; **no** se renombran los archivos originales dentro de `raw/`.

## Reglas de integridad

1. Todo `medidor_id` de `lecturas` debe existir en `medidores.csv`.
2. Todo `transformador_id` debe existir en `transformadores.csv` y pertenecer a un circuito.
3. Cada transformador debe tener exactamente un macromedidor asociado.
4. Los timestamps deben cubrir los 12 meses del año simulado.
5. La energía acumulada por medidor debe ser no decreciente salvo reinicio explícito.

## Muestra versionada (`data/sample/`)

Debe permitir ejecutar el sistema completo en minutos:

- 2 circuitos, 4 transformadores, 40 medidores.
- 3 meses de lecturas (o 12 meses con muy baja frecuencia).
- Los mismos nombres de archivo y columnas que `raw/`.

## Cálculo que consume este dataset

```text
Pérdida mensual(Tk, mes) = E_macromedidor(Tk, mes) − Σ E_smartmeter(m, mes)
% Pérdidas(Tk, mes)      = Pérdida mensual(Tk, mes) / E_macromedidor(Tk, mes) × 100 %
```

Umbral de crítico configurable en `perdidas.umbral_critico_pct` (valor inicial: 8 %).
