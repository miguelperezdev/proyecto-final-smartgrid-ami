#!/usr/bin/env bash
# Segunda tanda (2026-11-28) en 205m05: lo que falto del monolito (fallo y balance, 3 rep) y el protocolo completo
# de la distribuida en 1 PC, porque la primera tanda quedo con carga ajena. Cada corrida espera hasta 3 h a que
# la maquina se calme antes de medir.
set -uo pipefail
H=$HOME/ami_miguel; SIM=$H/app/simulador-ami; DIST=$H/app/arquitectura-distribuida; MONO=$H/app/monolito-base
LOG=$H/logs/orquestar2.log
m() { echo "[$(date '+%H:%M:%S')] $*" >> "$LOG"; }
export AMI_EXP_ESPERA_MAX_S=10800

m "Esperando calma (carga de 5 min < 1.0 y de 1 min < 1.5), hasta 24 h; si no llega, se cancela sin medir"
calma=0
for i in $(seq 1 1440); do
  read c1 c5 _ < /proc/loadavg
  awk -v a="$c1" -v b="$c5" 'BEGIN { exit !(a < 1.5 && b < 1.0) }' && { calma=1; break; }
  [[ $((i % 10)) -eq 1 ]] && m "  carga $c1 / $c5: esperando"
  sleep 60
done
if [[ $calma -eq 0 ]]; then m "ABORTADO: la maquina no se calmo en 24 h; no se midio nada"; exit 1; fi
read c1 c5 _ < /proc/loadavg; m "Calma ($c1 / $c5). Monolito: fallo y balance (3)"
cd "$SIM"
scripts/correr-experimento.sh --target monolith --escenarios fallo,balance >> "$LOG" 2>&1 \
  || m "AVISO: el experimento del monolito termino con codigo $?"
"$MONO/scripts/detener.sh" >> "$LOG" 2>&1

m "Distribuida en 1 PC: protocolo completo"
export AMI_EXP_INICIAR="$DIST/scripts/iniciar-todo.sh"
export AMI_EXP_DETENER="$DIST/scripts/nodo.sh ingesta detener"
export AMI_EXP_BALANCE="cd $H && $H/tools/jdk/bin/java -jar $(ls $DIST/build/libs/arquitectura-distribuida-*-all.jar) balance --config $DIST/config/arquitectura.yaml --anio 2025"
"$AMI_EXP_INICIAR" >> "$LOG" 2>&1
scripts/correr-experimento.sh --target distributed --etiqueta distribuida-1pc \
  --endpoint "IRecepcionDatagramas:tcp -h localhost -p 10100" >> "$LOG" 2>&1 \
  || m "AVISO: el experimento de la distribuida termino con codigo $?"
"$DIST/scripts/detener-todo.sh" >> "$LOG" 2>&1
m "TERMINADO"
