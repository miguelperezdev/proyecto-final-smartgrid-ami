#!/usr/bin/env bash
# Inicia el monolito en segundo plano (nohup), guarda el PID y espera a que la ingesta este lista.
# Uso: scripts/iniciar.sh [ruta del yaml]     Variables: AMI_HOME, AMI_JAVA, AMI_JAVA_OPTS, AMI_DB_URL
set -euo pipefail

MODULO="$(cd "$(dirname "$0")/.." && pwd)"
AMI_HOME="${AMI_HOME:-$HOME/ami_miguel}"
JAVA="${AMI_JAVA:-java}"
CONFIG="${1:-config/application.yaml}"
PID_ARCHIVO="$AMI_HOME/run/monolito.pid"
LOG="$AMI_HOME/logs/monolito-$(date +%Y%m%d-%H%M%S).log"
mkdir -p "$AMI_HOME/run" "$AMI_HOME/logs"

if [[ -f "$PID_ARCHIVO" ]] && kill -0 "$(cat "$PID_ARCHIVO")" 2>/dev/null; then
  echo "El monolito ya esta corriendo (PID $(cat "$PID_ARCHIVO"))"
  exit 1
fi

cd "$MODULO"
JAR="$(ls build/libs/monolito-base-*-all.jar | head -1)"
# shellcheck disable=SC2086
nohup "$JAVA" ${AMI_JAVA_OPTS:-} -jar "$JAR" servir --config "$CONFIG" > "$LOG" 2>&1 &
echo $! > "$PID_ARCHIVO"
echo "Monolito iniciado con PID $(cat "$PID_ARCHIVO"), log en $LOG"

for _ in $(seq 1 60); do
  if grep -q "Ingesta Ice lista" "$LOG"; then
    grep -E "Topologia|Consola|Ingesta Ice" "$LOG"
    exit 0
  fi
  if ! kill -0 "$(cat "$PID_ARCHIVO")" 2>/dev/null; then
    echo "El proceso termino al arrancar:"; tail -20 "$LOG"; rm -f "$PID_ARCHIVO"; exit 1
  fi
  sleep 1
done
echo "No se vio 'Ingesta Ice lista' en 60 s; revise $LOG"
exit 1
