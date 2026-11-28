#!/usr/bin/env bash
# Espera a que la maquina se calme y corre: lo que falta del monolito y el protocolo completo de la distribuida.
set -uo pipefail
H=$HOME/ami_miguel; SIM=$H/app/simulador-ami; DIST=$H/app/arquitectura-distribuida; MONO=$H/app/monolito-base
LOG=$H/logs/orquestar.log
m() { echo "[$(date '+%H:%M:%S')] $*" >> "$LOG"; }
m "Esperando calma (carga de 5 min < 1.0 y de 1 min < 1.5), hasta 24 h; si no llega, se cancela sin medir"
calma=0
for i in $(seq 1 1440); do
  read c1 c5 _ < /proc/loadavg
  awk -v a="$c1" -v b="$c5" 'BEGIN { exit !(a < 1.5 && b < 1.0) }' && { calma=1; break; }
  [[ $((i % 10)) -eq 1 ]] && m "  carga $c1 / $c5: esperando"
  sleep 60
done
if [[ $calma -eq 0 ]]; then m "ABORTADO: la maquina no se calmo en 24 h; no se midio nada"; exit 1; fi
read c1 c5 _ < /proc/loadavg; m "Calma ($c1 / $c5). Monolito: criticos (1) y fallo + balance (3)"
cd "$SIM"
scripts/correr-experimento.sh --target monolith --escenarios criticos --repeticiones 1 >> "$LOG" 2>&1
scripts/correr-experimento.sh --target monolith --escenarios fallo,balance >> "$LOG" 2>&1
"$MONO/scripts/detener.sh" >> "$LOG" 2>&1
m "Distribuida: protocolo completo"
export AMI_EXP_INICIAR="$DIST/scripts/iniciar-todo.sh"
export AMI_EXP_DETENER="$DIST/scripts/nodo.sh ingesta detener"
export AMI_EXP_BALANCE="cd $H && $H/tools/jdk/bin/java -jar $(ls $DIST/build/libs/arquitectura-distribuida-*-all.jar) balance --config $DIST/config/arquitectura.yaml --anio 2025"
"$AMI_EXP_INICIAR" >> "$LOG" 2>&1
scripts/correr-experimento.sh --target distributed --endpoint "IRecepcionDatagramas:tcp -h localhost -p 10100" >> "$LOG" 2>&1
"$DIST/scripts/detener-todo.sh" >> "$LOG" 2>&1
m "TERMINADO"
