#!/usr/bin/env bash
# Inicia el monolito en segundo plano (nohup), guarda el PID y espera a que la ingesta este lista.
# Uso: scripts/iniciar.sh [ruta del yaml]     Variables: AMI_HOME, AMI_JAVA, AMI_JAVA_OPTS, AMI_DB_URL
set -euo pipefail

MODULO="$(cd "$(dirname "$0")/.." && pwd)"
source "$(dirname "$0")/comun.sh"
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

# Si el puerto sigue ocupado se reintenta hasta AMI_ESPERA_PUERTO_S segundos. En la U los puertos efimeros
# empiezan en 9000 (ip_local_port_range): un cliente que reintenta contra localhost:9000 con el servidor caido
# puede salir del puerto 9000 y conectarse consigo mismo, y esa conexion ocupa el puerto hasta que Ice la cierra.
ESPERA_PUERTO_S="${AMI_ESPERA_PUERTO_S:-90}"
LIMITE=$(( $(date +%s) + ESPERA_PUERTO_S ))
while true; do
  # shellcheck disable=SC2086
  nohup "$JAVA" ${AMI_JAVA_OPTS:-} -jar "$JAR" servir --config "$CONFIG" > "$LOG" 2>&1 &
  echo $! > "$PID_ARCHIVO"
  echo "Monolito iniciado con PID $(cat "$PID_ARCHIVO"), log en $LOG"

  for _ in $(seq 1 60); do
    if grep -q "Ingesta Ice lista" "$LOG"; then
      grep -E "Topologia|Consola|Ingesta Ice" "$LOG"
      exit 0
    fi
    kill -0 "$(cat "$PID_ARCHIVO")" 2>/dev/null || break
    sleep 1
  done
  if kill -0 "$(cat "$PID_ARCHIVO")" 2>/dev/null; then
    echo "No se vio 'Ingesta Ice lista' en 60 s; revise $LOG"
    exit 1
  fi
  rm -f "$PID_ARCHIVO"
  if grep -q "Address already in use" "$LOG" && (( $(date +%s) < LIMITE )); then
    echo "Puerto ocupado: $(ss -tan 2>/dev/null | grep -E ':(9000|8080)\b' | awk '{print $1, $4, $5}' | head -3 | tr '\n' ';') reintento en 2 s"
    sleep 2
    continue
  fi
  echo "El proceso termino al arrancar:"; tail -20 "$LOG"
  exit 1
done
