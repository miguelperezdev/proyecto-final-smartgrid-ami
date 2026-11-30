#!/usr/bin/env bash
# Regenera en la U las muestras de trabajo a partir del dataset del curso (Parte I de AGENTS.md)
# y verifica los conteos esperados. El dataset es de solo lectura: todo se escribe en $AMI_HOME/salida (las rutas de la Parte I).
#
# Uso: scripts/preparar-muestras.sh [dev|mes|anual|todas]     (por defecto: todas)
# Las consultas leen 47 GB; correrlo en segundo plano:
#   nohup scripts/preparar-muestras.sh todas > ~/ami_miguel/logs/muestras.log 2>&1 &
#
# Variables:
#   AMI_HOME            carpeta de trabajo (por defecto ~/ami_miguel)
#   AMI_DATOS           dataset original (por defecto ~/ingesoft_iv_proyecto_final_datos/dataset_anual_completo)
#   AMI_DUCKDB_MEMORIA  memory_limit de DuckDB (por defecto 8GB)
set -euo pipefail
source "$(dirname "$0")/comun.sh"

DATOS="${AMI_DATOS:-$HOME/ingesoft_iv_proyecto_final_datos/dataset_anual_completo}"
MEMORIA="${AMI_DUCKDB_MEMORIA:-8GB}"
MUESTRAS="$AMI_HOME/salida"
TMP="$AMI_HOME/tmp/duckdb"
DUCKDB="$AMI_HOME/tools/duckdb"
QUE="${1:-todas}"

[[ -f "$DATOS/telemetria_ami_piloto.csv" ]] || { echo "No se encontro el dataset en $DATOS" >&2; exit 1; }
mkdir -p "$MUESTRAS" "$TMP" "$AMI_HOME/tools" "$AMI_HOME/logs"

marca() { echo "[$(date '+%H:%M:%S')] $*"; }

instalar_duckdb() {
  [[ -x "$DUCKDB" ]] && return
  marca "Descargando DuckDB CLI en $AMI_HOME/tools"
  local base="https://github.com/duckdb/duckdb/releases/latest/download"
  local trabajo; trabajo="$(mktemp -d "$AMI_HOME/tmp/duckdb-descarga.XXXX")"
  if descargar "$base/duckdb-cli-linux-amd64.tar.gz" "$trabajo/d.tar.gz" 2>/dev/null; then
    tar -xzf "$trabajo/d.tar.gz" -C "$trabajo"
  elif descargar "$base/duckdb_cli-linux-amd64.zip" "$trabajo/d.zip" 2>/dev/null; then
    (cd "$trabajo" && unzip -q d.zip)
  else
    echo "No se pudo descargar DuckDB; copie el binario a $DUCKDB" >&2; exit 1
  fi
  mv "$(find "$trabajo" -type f -name duckdb | head -1)" "$DUCKDB"
  chmod +x "$DUCKDB"
  rm -rf "$trabajo"
}

# Ejecuta SQL con los ajustes comunes; temporales siempre fuera del dataset.
duck() {
  "$DUCKDB" -batch -noheader -csv <<SQL
SET memory_limit='$MEMORIA';
SET preserve_insertion_order=false;
SET temp_directory='$TMP';
$1
SQL
}

verificar() {  # verificar "descripcion" "valor obtenido" "valor esperado"
  if [[ "$2" == "$3" ]]; then marca "OK  $1: $2"; else marca "FALLA $1: obtenido $2, esperado $3"; FALLAS=$((FALLAS + 1)); fi
}
FALLAS=0

muestra_mes() {
  local out="$MUESTRAS/mes_2025-01"
  mkdir -p "$out"
  if [[ ! -f "$out/telemetria.parquet" ]]; then
    marca "Extrayendo enero 2025 (lee los 47 GB)..."
    duck "COPY (SELECT * FROM read_csv_auto('$DATOS/telemetria_ami_piloto.csv')
            WHERE CAST(\"timestamp\" AS TIMESTAMP) >= TIMESTAMP '2025-01-01'
              AND CAST(\"timestamp\" AS TIMESTAMP) <  TIMESTAMP '2025-02-01')
          TO '$out/telemetria.parquet.tmp' (FORMAT PARQUET, COMPRESSION ZSTD);"
    mv "$out/telemetria.parquet.tmp" "$out/telemetria.parquet"
  fi
  cp "$DATOS"/{circuitos,transformadores,medidores,eventos_cuadrillas,balance_mensual_referencia}.csv "$out/"
  verificar "mes: filas" "$(duck "SELECT COUNT(*) FROM read_parquet('$out/telemetria.parquet');")" "64281600"
  verificar "mes: identificadores" "$(duck "SELECT COUNT(DISTINCT meter_id) FROM read_parquet('$out/telemetria.parquet');")" "720"
}

muestra_dev() {
  local mes="$MUESTRAS/mes_2025-01/telemetria.parquet" out="$MUESTRAS/dev_200k"
  [[ -f "$mes" ]] || muestra_mes
  mkdir -p "$out"
  duck "COPY (SELECT * FROM read_parquet('$mes') USING SAMPLE 200000 ROWS (reservoir, 42))
        TO '$out/telemetria.parquet' (FORMAT PARQUET, COMPRESSION ZSTD);"
  cp "$DATOS"/{circuitos,transformadores,medidores,eventos_cuadrillas,balance_mensual_referencia}.csv "$out/"
  verificar "dev: filas" "$(duck "SELECT COUNT(*) FROM read_parquet('$out/telemetria.parquet');")" "200000"
}

muestra_anual() {
  local out="$MUESTRAS/anual_16_transformadores" sel="$MUESTRAS/transformadores_seleccionados.csv"
  mkdir -p "$out"
  marca "Seleccionando 2 transformadores con mas y 2 con menos perdidas por circuito"
  duck "COPY (
          WITH ref AS (SELECT transformer_id, circuit_id, AVG(porcentaje_perdidas) AS promedio
                       FROM read_csv_auto('$DATOS/balance_mensual_referencia.csv') GROUP BY 1, 2),
          ranking AS (SELECT *, row_number() OVER (PARTITION BY circuit_id ORDER BY promedio DESC) AS alto,
                                row_number() OVER (PARTITION BY circuit_id ORDER BY promedio ASC)  AS bajo FROM ref)
          SELECT transformer_id FROM ranking WHERE alto <= 2 OR bajo <= 2 ORDER BY transformer_id
        ) TO '$sel' (HEADER, DELIMITER ',');"
  verificar "anual: seleccion" "$(tail -n +2 "$sel" | paste -sd' ')" \
    "T-102 T-110 T-111 T-115 T-205 T-208 T-213 T-215 T-303 T-307 T-308 T-315 T-401 T-409 T-410 T-412"

  if [[ ! -f "$out/telemetria.parquet" ]]; then
    marca "Extrayendo el anio de los 16 transformadores (lee los 47 GB)..."
    duck "COPY (SELECT t.* FROM read_csv_auto('$DATOS/telemetria_ami_piloto.csv') t
                WHERE t.transformer_id IN (SELECT transformer_id FROM read_csv_auto('$sel')))
          TO '$out/telemetria.parquet.tmp' (FORMAT PARQUET, COMPRESSION ZSTD);"
    mv "$out/telemetria.parquet.tmp" "$out/telemetria.parquet"
  fi

  marca "Recortando los CSV pequenos"
  local filtro="transformer_id IN (SELECT transformer_id FROM read_csv_auto('$sel'))"
  for f in transformadores medidores balance_mensual_referencia; do
    duck "COPY (SELECT * FROM read_csv_auto('$DATOS/$f.csv') WHERE $filtro) TO '$out/$f.csv' (HEADER, DELIMITER ',');"
  done
  duck "COPY (SELECT * FROM read_csv_auto('$DATOS/circuitos.csv')
              WHERE circuit_id IN (SELECT DISTINCT circuit_id FROM read_csv_auto('$out/transformadores.csv')))
        TO '$out/circuitos.csv' (HEADER, DELIMITER ',');"
  cp "$DATOS/eventos_cuadrillas.csv" "$out/"

  local p="read_parquet('$out/telemetria.parquet')"
  verificar "anual: filas" "$(duck "SELECT COUNT(*) FROM $p;")" "151372800"
  verificar "anual: identificadores" "$(duck "SELECT COUNT(DISTINCT meter_id) FROM $p;")" "144"
  verificar "anual: filas por identificador (min,max)" "$(duck "SELECT MIN(n) || ',' || MAX(n) FROM (SELECT COUNT(*) n FROM $p GROUP BY meter_id);")" "1051200,1051200"
  verificar "anual: filas de macromedidores" "$(duck "SELECT COUNT(*) FROM $p WHERE meter_id LIKE 'MACRO%';")" "16819200"
  verificar "anual: lineas de transformadores.csv" "$(wc -l < "$out/transformadores.csv" | tr -d ' ')" "17"
  verificar "anual: lineas de balance_mensual_referencia.csv" "$(wc -l < "$out/balance_mensual_referencia.csv" | tr -d ' ')" "193"
}

instalar_duckdb
case "$QUE" in
  dev)   muestra_dev ;;
  mes)   muestra_mes ;;
  anual) muestra_anual ;;
  todas) muestra_mes; muestra_dev; muestra_anual ;;
  *) echo "Uso: $0 [dev|mes|anual|todas]" >&2; exit 2 ;;
esac

if [[ $FALLAS -gt 0 ]]; then marca "Terminado con $FALLAS comprobaciones fallidas"; exit 1; fi
marca "Muestras listas en $MUESTRAS"
