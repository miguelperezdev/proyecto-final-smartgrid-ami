#!/usr/bin/env bash
# PostgreSQL en espacio de usuario, sin sudo: initdb + pg_ctl sobre una carpeta propia.
# Sirve igual en el portatil y en la PC de la U (si tiene los binarios de PostgreSQL).
#
# Uso: scripts/postgres-usuario.sh iniciar | detener | estado | psql
#
# Variables:
#   AMI_HOME        carpeta de trabajo (por defecto ~/ami_miguel)
#   AMI_PG_DATOS    carpeta del cluster (por defecto $AMI_HOME/pgdata)
#   AMI_PG_PUERTO   puerto (por defecto 5432)
#   AMI_PG_BIN      carpeta de binarios (por defecto se detecta)
set -euo pipefail

AMI_HOME="${AMI_HOME:-$HOME/ami_miguel}"
DATOS="${AMI_PG_DATOS:-$AMI_HOME/pgdata}"
PUERTO="${AMI_PG_PUERTO:-5432}"
SOCKET="$AMI_HOME/run"
LOG="$AMI_HOME/logs/postgres.log"

detectar_bin() {
  if [[ -n "${AMI_PG_BIN:-}" ]]; then echo "$AMI_PG_BIN"; return; fi
  if command -v pg_config >/dev/null 2>&1 && [[ -x "$(pg_config --bindir)/initdb" ]]; then
    pg_config --bindir; return
  fi
  local candidato
  candidato="$(ls -d /usr/lib/postgresql/*/bin 2>/dev/null | sort -V | tail -1 || true)"
  if [[ -n "$candidato" && -x "$candidato/initdb" ]]; then echo "$candidato"; return; fi
  if [[ -x "$AMI_HOME/tools/pgsql/bin/initdb" ]]; then echo "$AMI_HOME/tools/pgsql/bin"; return; fi
  echo "No se encontraron binarios de PostgreSQL (initdb). Defina AMI_PG_BIN." >&2
  exit 1
}

BIN="$(detectar_bin)"
mkdir -p "$SOCKET" "$(dirname "$LOG")"
chmod 700 "$SOCKET"

psql_local() {
  "$BIN/psql" -h "$SOCKET" -p "$PUERTO" -d postgres -v ON_ERROR_STOP=1 "$@"
}

case "${1:-}" in
  iniciar)
    if [[ ! -f "$DATOS/PG_VERSION" ]]; then
      echo "Creando cluster en $DATOS"
      "$BIN/initdb" -D "$DATOS" -U "$USER" --auth-local=trust --auth-host=scram-sha-256 --encoding=UTF8 --locale=C.UTF-8 >/dev/null
      cat >> "$DATOS/postgresql.conf" <<CONF

# --- Ajustes del proyecto Smart Grid AMI ---
listen_addresses = 'localhost'
port = $PUERTO
unix_socket_directories = '$SOCKET'
# Evita checkpoints continuos durante el COPY de millones de filas.
max_wal_size = 8GB
shared_buffers = 512MB
work_mem = 64MB
maintenance_work_mem = 512MB
CONF
    fi
    if "$BIN/pg_ctl" -D "$DATOS" status >/dev/null 2>&1; then
      echo "PostgreSQL ya estaba corriendo en el puerto $PUERTO"
    else
      "$BIN/pg_ctl" -D "$DATOS" -l "$LOG" -w start >/dev/null
      echo "PostgreSQL iniciado en localhost:$PUERTO (datos en $DATOS, log en $LOG)"
    fi
    # Usuario y bases del proyecto (idempotente).
    psql_local -tAc "SELECT 1 FROM pg_roles WHERE rolname = 'ami'" | grep -q 1 \
      || psql_local -c "CREATE ROLE ami LOGIN PASSWORD 'ami'" >/dev/null
    for bd in ami_monolito ami_series ami_cod; do
      psql_local -tAc "SELECT 1 FROM pg_database WHERE datname = '$bd'" | grep -q 1 \
        || psql_local -c "CREATE DATABASE $bd OWNER ami" >/dev/null
    done
    echo "Bases listas: ami_monolito, ami_series, ami_cod (usuario ami)"
    ;;
  detener)
    "$BIN/pg_ctl" -D "$DATOS" -w stop -m fast
    ;;
  estado)
    "$BIN/pg_ctl" -D "$DATOS" status || true
    ;;
  psql)
    shift
    "$BIN/psql" -h "$SOCKET" -p "$PUERTO" -U ami -d ami_monolito "$@"
    ;;
  *)
    echo "Uso: $0 iniciar | detener | estado | psql [args]" >&2
    exit 2
    ;;
esac
