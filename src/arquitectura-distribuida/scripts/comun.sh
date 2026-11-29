#!/usr/bin/env bash
# Funciones comunes de los scripts de la arquitectura distribuida. Se carga con "source".
# Variables: AMI_HOME (por defecto ~/ami_miguel), AMI_JAVA, AMI_JAVA_OPTS, AMI_CONFIG
set -euo pipefail
MODULO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
AMI_HOME="${AMI_HOME:-$HOME/ami_miguel}"
# Ajustes de la maquina (puertos de PostgreSQL, URL de las bases): los mismos que usa el monolito.
if [[ -f "$AMI_HOME/entorno.sh" ]]; then source "$AMI_HOME/entorno.sh"; fi
# Modo mantenimiento (bd-mantenimiento.sh bloquear): mientras exista el candado no arranca nada que escriba en la
# base. Detener siempre se permite. El despliegue propio pasa AMI_MANTENIMIENTO_PROPIO=1.
case "$(basename "$0")" in
  detener*|bd-mantenimiento.sh|postgres-usuario.sh|diagnostico-u.sh|preparar-*.sh|desplegar.sh|empaquetar.sh|generar-certificados.sh) ;;
  *)
    if [[ -f "$AMI_HOME/run/mantenimiento.lock" && "${AMI_MANTENIMIENTO_PROPIO:-0}" != 1 && " $* " != *" detener "* ]]; then
      echo "DETENIDO: la base esta en mantenimiento ($(cat "$AMI_HOME/run/mantenimiento.lock"))." >&2
      echo "Consulte: scripts/bd-mantenimiento.sh estado" >&2
      exit 3
    fi ;;
esac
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
  # Puerto ocupado: se reintenta hasta AMI_ESPERA_PUERTO_S. En la U los puertos efimeros empiezan en 9000, asi que
  # un cliente que reintenta contra un nodo caido en la misma PC puede quedar conectado consigo mismo en su puerto.
  local limite=$(( $(date +%s) + ${AMI_ESPERA_PUERTO_S:-90} ))
  cd "$AMI_HOME"
  while true; do
    : > "$log"
    # shellcheck disable=SC2086
    nohup "$JAVA" ${AMI_JAVA_OPTS:-} -jar "$(jar)" "$cmd" --config "$CONFIG" "$@" > "$log" 2>&1 &
    echo $! > "$AMI_HOME/run/$nombre.pid"
    for _ in $(seq 1 90); do
      if grep -q "$listo" "$log"; then echo "$nombre listo (PID $(cat "$AMI_HOME/run/$nombre.pid")), log $log"; return 0; fi
      vivo "$nombre" || break
      sleep 1
    done
    if vivo "$nombre"; then echo "$nombre no mostro '$listo' en 90 s; revise $log"; return 1; fi
    rm -f "$AMI_HOME/run/$nombre.pid"
    if grep -q "Address already in use" "$log" && (( $(date +%s) < limite )); then
      echo "$nombre: puerto ocupado, reintento en 2 s"; sleep 2; continue
    fi
    echo "$nombre termino al arrancar:"; tail -20 "$log"; return 1
  done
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
