#!/usr/bin/env bash
# Supervisor de la segunda tanda (2026-11-28). Corre en 205m04 y reemplaza la espera de orquestar-b2.sh:
#  1. Vigila a A2 (orquestar2.sh en 205m05) hasta que termine, aborte, muera o se estanque (log quieto 4 h).
#  2. Revisa con faltantes-experimento.sh que monolito (fallo, balance) y distribuida en 1 PC (todo) tengan
#     3 repeticiones limpias; lo que falte lo repite en 205m05 con correr-a.sh, hasta 3 rondas.
#  3. Corre la variante de 4 PC (orquestar-b2.sh) solo con los escenarios que le falten, hasta 3 rondas.
# Nunca corre dos variantes a la vez: comparten 205m05 (PostgreSQL y nodos 3 y 4) y la carga ensucia la medicion.
set -uo pipefail
H=$HOME/ami_miguel; LOG="${AMI_SUP_LOG:-$H/logs/supervisor.log}"
# AMI_SUP_ESPERAR_LOG=<log local>: antes de empezar, espera a que ese log diga TERMINADO (otra pasada en curso).
# AMI_SUP_SIN_FASE1=1: no vigila a orquestar2.sh (ya termino); va directo a revisar y reparar.
S="ssh -i $H/llaves/orquestar -o UserKnownHostsFile=$H/llaves/known_hosts -o BatchMode=yes -o ConnectTimeout=20"
U5=swarch@192.168.7.65
DESDE_A=20261128-083108     # inicio de la segunda tanda en 205m05 (lo anterior quedo con carga ajena)
DESDE_B=20261128-005709     # la primera tanda de 4 PC tiene corridas limpias que siguen sirviendo
TODOS=nominal,rafaga,concurrencia,criticos,fallo,balance
RONDAS=3; ESTANCADO_S=14400; PAUSA_S=300
FALT=app/simulador-ami/scripts/faltantes-experimento.sh
m() { echo "[$(date '+%F %H:%M:%S')] $*" >> "$LOG"; }

# remoto <comando>: ssh a 205m05 con reintentos (ZeroTier o la red de la sala pueden fallar un rato).
remoto() {
  local i salida
  for i in $(seq 1 12); do
    if salida="$($S $U5 "$1" 2>>"$LOG")"; then printf '%s\n' "$salida"; return 0; fi
    sleep 60
  done
  m "  sin respuesta de 205m05 tras 12 intentos: $1"; return 1
}

# faltan_a <variante> <escenarios>: escenarios incompletos en 205m05. Si no se puede saber, devuelve error.
faltan_a() { remoto "cd ~/ami_miguel && $FALT $1 $DESDE_A $2 2>/dev/null"; }

# vigilar <log remoto> <archivo pid remoto> <marca de fin>: espera a que un proceso de 205m05 acabe.
vigilar() {
  local log="$1" pidf="$2" fin="$3" e
  while true; do
    e="$(remoto "grep -oE '$fin' $log | tail -1; kill -0 \$(cat $pidf 2>/dev/null) 2>/dev/null && echo VIVO; echo EDAD \$(( \$(date +%s) - \$(stat -c %Y $log) ))")" \
      || { sleep "$PAUSA_S"; continue; }
    if grep -qE "^($fin)" <<< "$e"; then m "  $(basename "$log"): $(grep -oE "^($fin).*" <<< "$e" | head -1)"; return 0; fi
    if ! grep -q VIVO <<< "$e"; then m "  $(basename "$log"): el proceso murio sin terminar"; return 1; fi
    local edad; edad="$(awk '/^EDAD/ {print $2}' <<< "$e")"
    if (( ${edad:-0} > ESTANCADO_S )); then
      m "  $(basename "$log"): sin avances en $((ESTANCADO_S / 3600)) h; se detiene su grupo de procesos"
      remoto "kill -TERM -- -\$(cat $pidf) 2>/dev/null; sleep 30; kill -KILL -- -\$(cat $pidf) 2>/dev/null; true"
      return 1
    fi
    sleep "$PAUSA_S"
  done
}

limpiar_u5() {
  remoto "~/ami_miguel/app/monolito-base/scripts/detener.sh; ~/ami_miguel/app/arquitectura-distribuida/scripts/detener-todo.sh" >> "$LOG" 2>&1 || true
}

# correr_a <variante> <escenarios>: tanda de reparacion en 205m05, en segundo plano alla y vigilada desde aqui.
correr_a() {
  local log="~/ami_miguel/logs/correr-a-$1-$(date +%Y%m%d-%H%M%S).log" pidf="~/ami_miguel/run/correr-a.pid"
  m "  reparando $1: $2"
  remoto "setsid nohup ~/ami_miguel/tmp/correr-a.sh $1 $2 > $log 2>&1 < /dev/null & echo \$! > $pidf" || return 1
  vigilar "$log" "$pidf" "CORRER_A_FIN [0-9]+" || limpiar_u5
}

if [[ -n "${AMI_SUP_ESPERAR_LOG:-}" ]]; then
  m "Esperando a que $(basename "$AMI_SUP_ESPERAR_LOG") diga TERMINADO"
  until grep -qE "] TERMINADO$" "$AMI_SUP_ESPERAR_LOG" 2>/dev/null; do sleep "$PAUSA_S"; done
fi
if [[ "${AMI_SUP_SIN_FASE1:-0}" == 1 ]]; then
  m "Supervisor iniciado sin fase 1 (orquestar2.sh ya termino)"
else
  m "Supervisor iniciado. Fase 1: vigilar A2 (orquestar2.sh en 205m05)"
  vigilar "~/ami_miguel/logs/orquestar2.log" "~/ami_miguel/run/orquestar2.pid" "TERMINADO|ABORTADO" || limpiar_u5
fi

m "Fase 2: completar monolito y distribuida en 1 PC"
for ronda in $(seq 1 "$RONDAS"); do
  fm="$(faltan_a monolith fallo,balance)" || { m "  no se pudo revisar el monolito"; fm=fallo,balance; }
  fd="$(faltan_a distribuida-1pc "$TODOS")" || { m "  no se pudo revisar la distribuida 1 PC"; fd="$TODOS"; }
  if [[ -z "$fm" && -z "$fd" ]]; then m "  ronda $ronda: monolito y distribuida 1 PC completos"; break; fi
  m "  ronda $ronda: faltan monolito [$fm] y distribuida 1 PC [$fd]"
  [[ -n "$fm" ]] && correr_a monolith "$fm"
  [[ -n "$fd" ]] && correr_a distribuida-1pc "$fd"
done
limpiar_u5

m "Fase 3: distribuida en 4 PC"
for ronda in $(seq 1 "$RONDAS"); do
  fb="$(cd "$H" && $FALT distribuida-4pc "$DESDE_B" "$TODOS" 2>/dev/null)"
  if [[ -z "$fb" ]]; then m "  ronda $ronda: distribuida 4 PC completa"; break; fi
  m "  ronda $ronda: faltan [$fb]"
  AMI_B_SIN_ESPERA=1 AMI_B_ESCENARIOS="$fb" timeout 12h "$H/tmp/orquestar-b2.sh" \
    || m "  orquestar-b2.sh termino con codigo $? (ver orquestar-b2.log)"
done

m "Resumen (repeticiones limpias por escenario):"
{ remoto "cd ~/ami_miguel && $FALT monolith $DESDE_A fallo,balance 2>&1 >/dev/null; $FALT distribuida-1pc $DESDE_A $TODOS 2>&1 >/dev/null"
  cd "$H" && $FALT distribuida-4pc "$DESDE_B" "$TODOS" 2>&1 >/dev/null; } | sed 's/^/    /' >> "$LOG"
m "TERMINADO"
