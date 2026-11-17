#!/usr/bin/env bash
# Detiene el monolito por su PID (SIGTERM y cierre ordenado). Nunca usa pkill: la maquina es compartida.
set -euo pipefail

AMI_HOME="${AMI_HOME:-$HOME/ami_miguel}"
PID_ARCHIVO="$AMI_HOME/run/monolito.pid"

if [[ ! -f "$PID_ARCHIVO" ]]; then
  echo "No hay $PID_ARCHIVO: el monolito no fue iniciado con scripts/iniciar.sh"
  exit 0
fi
PID="$(cat "$PID_ARCHIVO")"
if kill -0 "$PID" 2>/dev/null; then
  kill -TERM "$PID"
  for _ in $(seq 1 20); do
    kill -0 "$PID" 2>/dev/null || break
    sleep 1
  done
  if kill -0 "$PID" 2>/dev/null; then
    echo "No termino en 20 s; enviando SIGKILL a $PID"
    kill -KILL "$PID"
  fi
  echo "Monolito detenido (PID $PID)"
else
  echo "El PID $PID ya no estaba corriendo"
fi
rm -f "$PID_ARCHIVO"
