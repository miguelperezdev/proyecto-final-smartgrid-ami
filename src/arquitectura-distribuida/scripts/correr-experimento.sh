#!/usr/bin/env bash
# Corre los escenarios de D8 contra una implementacion y deja los CSV en $AMI_HOME/resultados/<etiqueta>/.
# Uso: scripts/correr-experimento.sh <monolith|distributed> <host del servidor> [repeticiones]
# Requisitos: la implementacion elegida ya esta arriba y con la muestra anual importada.
# Mismo guion para las dos implementaciones: solo cambia el destino (puerto 9000 vs 10100).
# Variables: SIM_JAR, SIM_CONFIG, SIM_TOPOLOGIA (carpeta de la muestra), AMI_DURACION (s por escenario, 60), AMI_TASAS ("100 500 1000 5000")
source "$(dirname "$0")/comun.sh"
TARGET="${1:?monolith|distributed}"; HOST="${2:?host del servidor}"; REP="${3:-3}"
case "$TARGET" in monolith) PUERTO=9000 ;; distributed) PUERTO=10100 ;; *) echo "destino invalido"; exit 2 ;; esac
SIM_DIR="$(dirname "$MODULO")/simulador-ami"
SIM_JAR="${SIM_JAR:-$(ls "$SIM_DIR"/build/libs/simulador-ami-*-all.jar | head -1)}"
SIM_CONFIG="${SIM_CONFIG:-$SIM_DIR/config/simulacion.yaml}"
# En el portatil la muestra esta en data/raw; en la U, en $AMI_HOME/salida.
TOPOLOGIA="${SIM_TOPOLOGIA:-$SIM_DIR/../../data/raw/muestra_ami/anual_16_transformadores}"
[[ -f "$TOPOLOGIA/medidores.csv" ]] || TOPOLOGIA="${SIM_TOPOLOGIA:-$AMI_HOME/salida/anual_16_transformadores}"
[[ -f "$TOPOLOGIA/medidores.csv" ]] || { echo "No hay medidores.csv en $TOPOLOGIA; defina SIM_TOPOLOGIA"; exit 2; }
TOPOLOGIA="$(realpath "$TOPOLOGIA")"
DUR="${AMI_DURACION:-60}"; TASAS="${AMI_TASAS:-100 500 1000 5000}"
OUT="$AMI_HOME/resultados/$TARGET-$(date +%Y%m%d-%H%M%S)"; mkdir -p "$OUT"
ENDPOINT="IRecepcionDatagramas:tcp -h $HOST -p $PUERTO"

sim() { # sim <etiqueta> args...
  local et="$1"; shift
  ( cd "$SIM_DIR" && "$JAVA" -jar "$SIM_JAR" --config "$SIM_CONFIG" --endpoint "$ENDPOINT" \
      --topologia "$TOPOLOGIA" "$@" ) > "$OUT/$et.log" 2>&1 || true
  cp -f "$SIM_DIR"/resultados/simulador-resumen.csv "$OUT/$et-resumen.csv" 2>/dev/null || true
  grep -E "throughput|latencia" "$OUT/$et.log" | sed "s/^/[$et] /"
}

{
  echo "# $(date -Is) destino=$TARGET host=$HOST repeticiones=$REP duracion=${DUR}s"
  echo "# uptime: $(uptime)"; echo "# nproc: $(nproc)"
  ping -c 20 -q "$HOST" 2>&1 | tail -2 | sed 's/^/# ping: /'
} | tee "$OUT/entorno.txt"

for r in $(seq 1 "$REP"); do
  echo "== Repeticion $r de $REP"
  sim "nominal-$r" --modo nominal --duracion "$DUR"
  for t in $TASAS; do
    sim "rafaga-$t-$r" --modo rafaga --tasa "$t" --duracion "$DUR"
  done
  sim "criticos-$r" --modo rafaga --tasa 1000 --duracion "$DUR" --forzar-last-gasp 50 --forzar-tamper 50
  echo "# uptime tras repeticion $r: $(uptime)" >> "$OUT/entorno.txt"
done
echo "Resultados en $OUT. El balance anual se mide aparte: ver docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md (seccion Pruebas)."
