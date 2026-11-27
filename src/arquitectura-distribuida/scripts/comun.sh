#!/usr/bin/env bash
# Funciones comunes de los scripts de la arquitectura distribuida. Se carga con "source".
# Variables: AMI_HOME (por defecto ~/ami_miguel), AMI_JAVA, AMI_JAVA_OPTS, AMI_CONFIG
set -euo pipefail
MODULO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
AMI_HOME="${AMI_HOME:-$HOME/ami_miguel}"
# Ajustes de la maquina (puertos de PostgreSQL, URL de las bases): los mismos que usa el monolito.
if [[ -f "$AMI_HOME/entorno.sh" ]]; then source "$AMI_HOME/entorno.sh"; fi
# Java 21: AMI_JAVA, luego el JDK portatil de preparar-java.sh (en la U el del sistema es 17), luego el del PATH.
if [[ -n "${AMI_JAVA:-}" ]]; then JAVA="$AMI_JAVA"
elif [[ -x "$AMI_HOME/tools/jdk/bin/java" ]]; then JAVA="$AMI_HOME/tools/jdk/bin/java"
else JAVA=java; fi
# IceBox e IceStorm desempaquetados sin sudo por "scripts/icestorm.sh instalar".
ICE_PORTATIL="$AMI_HOME/tools/ice"
if [[ -x "$ICE_PORTATIL/usr/bin/icebox" ]]; then
  export PATH="$ICE_PORTATIL/usr/bin:$PATH"
  export LD_LIBRARY_PATH="$ICE_PORTATIL/usr/lib/x86_64-linux-gnu${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
fi
CONFIG="${AMI_CONFIG:-$MODULO/config/arquitectura.yaml}"
mkdir -p "$AMI_HOME/run" "$AMI_HOME/logs" "$AMI_HOME/resultados"

jar() { ls "$MODULO"/build/libs/arquitectura-distribuida-*-all.jar 2>/dev/null | head -1 || true; }

vivo() { [[ -f "$AMI_HOME/run/$1.pid" ]] && kill -0 "$(cat "$AMI_HOME/run/$1.pid")" 2>/dev/null; }

# iniciar_nodo <nombre> <comando> [args...]: arranca en segundo plano y espera la linea "listo".
iniciar_nodo() {
  local nombre="$1" cmd="$2" listo="$3"; shift 3
  if vivo "$nombre"; then echo "$nombre ya corre (PID $(cat "$AMI_HOME/run/$nombre.pid"))"; return 0; fi
  local log="$AMI_HOME/logs/$nombre-$(date +%Y%m%d-%H%M%S).log"
  touch "$log"; cd "$AMI_HOME"
  # shellcheck disable=SC2086
  nohup "$JAVA" ${AMI_JAVA_OPTS:-} -jar "$(jar)" "$cmd" --config "$CONFIG" "$@" > "$log" 2>&1 &
  echo $! > "$AMI_HOME/run/$nombre.pid"
  for _ in $(seq 1 90); do
    if grep -q "$listo" "$log"; then echo "$nombre listo (PID $(cat "$AMI_HOME/run/$nombre.pid")), log $log"; return 0; fi
    if ! vivo "$nombre"; then echo "$nombre termino al arrancar:"; tail -20 "$log"; rm -f "$AMI_HOME/run/$nombre.pid"; return 1; fi
    sleep 1
  done
  echo "$nombre no mostro '$listo' en 90 s; revise $log"; return 1
}

# detener_nodo <nombre>: SIGTERM por PID (nunca pkill: la maquina es compartida).
detener_nodo() {
  local nombre="$1" pidf="$AMI_HOME/run/$1.pid"
  if [[ ! -f "$pidf" ]]; then return 0; fi
  local pid; pid="$(cat "$pidf")"
  if kill -0 "$pid" 2>/dev/null; then
    kill -TERM "$pid"
    for _ in $(seq 1 30); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
    kill -0 "$pid" 2>/dev/null && { echo "$nombre no termino en 30 s; SIGKILL"; kill -KILL "$pid"; }
    echo "$nombre detenido (PID $pid)"
  fi
  rm -f "$pidf"
}
