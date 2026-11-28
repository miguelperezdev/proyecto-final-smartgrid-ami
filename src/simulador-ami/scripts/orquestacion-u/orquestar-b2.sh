#!/usr/bin/env bash
# Segunda tanda (2026-11-28) de la variante B (4 PC): repite nominal, rafaga, fallo y balance, que quedaron con carga ajena.
#   205m05: PostgreSQL, nodo 3 y nodo 4 (los datos no se mueven) | 205m02: nodo 2 e IceStorm | 205m03: nodo 5
set -uo pipefail
H=$HOME/ami_miguel; LOG=$H/logs/orquestar-b2.log; export AMI_EXP_ESPERA_MAX_S=10800
S="ssh -i $H/llaves/orquestar -o UserKnownHostsFile=$H/llaves/known_hosts -o BatchMode=yes -o ConnectTimeout=20"
U5=swarch@192.168.7.65; U2=swarch@192.168.7.62; U3=swarch@192.168.7.63
DD='cd ~/ami_miguel/app/arquitectura-distribuida &&'
m() { echo "[$(date '+%H:%M:%S')] $*" >> "$LOG"; }
puerto() { timeout 3 bash -c "echo > /dev/tcp/$1/$2" 2>/dev/null; }
esperar_puerto() { for _ in $(seq 1 60); do puerto "$1" "$2" && return 0; sleep 10; done; m "  $1:$2 no abrio en 10 min"; return 1; }

m "Esperando a que termine el orquestador de 205m05 (monolito y distribuida en 1 PC), hasta 30 h"
fin_a=""; [[ "${AMI_B_SIN_ESPERA:-0}" == 1 ]] && fin_a=TERMINADO   # lo lanza el supervisor cuando A ya termino
for i in $(seq 1 1800); do
  [[ -n "$fin_a" ]] && break
  fin_a="$($S $U5 'grep -oE "TERMINADO|ABORTADO" ~/ami_miguel/logs/orquestar2.log | tail -1')"
  [[ -n "$fin_a" ]] && break
  sleep 60
done
if [[ "$fin_a" != TERMINADO ]]; then m "ABORTADO: el orquestador de 205m05 no termino (${fin_a:-sin respuesta}); no se midio la variante B"; exit 1; fi
m "Levantando nodos: 3 y 4 en 205m05, IceStorm y 2 en 205m02, 5 en 205m03"
$S $U5 "$DD scripts/nodo.sh almacenamiento iniciar" >> "$LOG" 2>&1; esperar_puerto 192.168.7.65 10200
$S $U2 "$DD scripts/icestorm.sh iniciar && scripts/nodo.sh ingesta iniciar" >> "$LOG" 2>&1; esperar_puerto 192.168.7.62 10100
$S $U5 "$DD scripts/nodo.sh analitica iniciar" >> "$LOG" 2>&1; esperar_puerto 192.168.7.65 10300
$S $U3 "$DD scripts/nodo.sh aplicacion iniciar" >> "$LOG" 2>&1; esperar_puerto 192.168.7.63 10443

export AMI_TOPOLOGIA=$H/topologia
export AMI_EXP_CARGA_REMOTA="for h in $U2 $U3 $U5; do $S \$h cat /proc/loadavg; done"
export AMI_EXP_INICIAR="$S $U2 '$DD scripts/icestorm.sh iniciar && scripts/nodo.sh ingesta iniciar'"
export AMI_EXP_DETENER="$S $U2 '$DD scripts/nodo.sh ingesta detener'"
export AMI_EXP_BALANCE="$S $U5 'source ~/ami_miguel/entorno.sh; cd ~/ami_miguel && tools/jdk/bin/java -jar app/arquitectura-distribuida/build/libs/arquitectura-distribuida-0.1.0-all.jar balance --config app/arquitectura-distribuida/config/arquitectura.yaml --anio 2025'"
m "Protocolo completo contra 192.168.7.62:10100"
cd $H/app/simulador-ami
scripts/correr-experimento.sh --target distributed --etiqueta distribuida-4pc --escenarios "${AMI_B_ESCENARIOS:-nominal,rafaga,fallo,balance}" \
  --endpoint "IRecepcionDatagramas:tcp -h 192.168.7.62 -p 10100" >> "$LOG" 2>&1
m "Deteniendo nodos"
$S $U3 "$DD scripts/nodo.sh aplicacion detener" >> "$LOG" 2>&1
$S $U2 "$DD scripts/nodo.sh ingesta detener; scripts/icestorm.sh detener" >> "$LOG" 2>&1
$S $U5 "$DD scripts/nodo.sh analitica detener; scripts/nodo.sh almacenamiento detener" >> "$LOG" 2>&1
m "TERMINADO"
