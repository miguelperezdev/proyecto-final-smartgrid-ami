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
# Vivo = existe y no es zombie (un zombie ya termino; solo falta que su padre lo recoja).
vivo() { kill -0 "$1" 2>/dev/null && [[ "$(ps -o stat= -p "$1" 2>/dev/null)" != Z* ]]; }

if vivo "$PID"; then
  kill -TERM "$PID"
  for _ in $(seq 1 20); do
    vivo "$PID" || break
    sleep 1
  done
  if vivo "$PID"; then
    echo "No termino en 20 s; enviando SIGKILL a $PID"
    kill -KILL "$PID" 2>/dev/null || true   # pudo terminar justo entre la revision y el SIGKILL
  fi
  echo "Monolito detenido (PID $PID)"
else
  echo "El PID $PID ya no estaba corriendo"
fi
rm -f "$PID_ARCHIVO"
