#!/usr/bin/env bash
# PostgreSQL en espacio de usuario, sin sudo: initdb + pg_ctl sobre una carpeta propia.
# Sirve igual en el portatil y en la PC de la U (si tiene los binarios de PostgreSQL).
#
# Uso: scripts/postgres-usuario.sh instalar | iniciar | detener | estado | psql
#   instalar: si la maquina no trae binarios de PostgreSQL, baja los paquetes .deb de Ubuntu con
#             `apt-get download` (no necesita sudo) y los desempaqueta en $AMI_HOME/tools/pg.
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
  candidato="$(ls -d "$AMI_HOME"/tools/pg/usr/lib/postgresql/*/bin 2>/dev/null | sort -V | tail -1 || true)"
  if [[ -n "$candidato" && -x "$candidato/initdb" ]]; then echo "$candidato"; return; fi
  echo "No se encontraron binarios de PostgreSQL (initdb). Defina AMI_PG_BIN." >&2
  exit 1
}

# Paquete de Ubuntu 24.04 que trae cada libreria que PostgreSQL puede necesitar.
paquete_de() {
  case "$1" in
    libicu*)             echo libicu74 ;;
    libxml2.so*)         echo libxml2 ;;
    libxslt.so*)         echo libxslt1.1 ;;
    libldap.so*|liblber.so*) echo libldap2 ;;
    libsasl2.so*)        echo libsasl2-2 ;;
    libgssapi_krb5.so*)  echo libgssapi-krb5-2 ;;
    libkrb5.so*)         echo libkrb5-3 ;;
    libk5crypto.so*)     echo libk5crypto3 ;;
    libkrb5support.so*)  echo libkrb5support0 ;;
    libkeyutils.so*)     echo libkeyutils1 ;;
    liblz4.so*)          echo liblz4-1 ;;
    libzstd.so*)         echo libzstd1 ;;
    libnuma.so*)         echo libnuma1 ;;
    libsystemd.so*)      echo libsystemd0 ;;
    libpam.so*)          echo libpam0g ;;
    libedit.so*)         echo libedit2 ;;
    libbsd.so*)          echo libbsd0 ;;
    libmd.so*)           echo libmd0 ;;
    libreadline.so*)     echo libreadline8t64 ;;
    libssl.so*|libcrypto.so*) echo libssl3t64 ;;
    libz.so*)            echo zlib1g ;;
    libuuid.so*)         echo libuuid1 ;;
    *) ;;
  esac
}

# Librerias que el cargador no encuentra para los binarios ya desempaquetados.
librerias_faltantes() {
  local raiz="$AMI_HOME/tools/pg"
  LD_LIBRARY_PATH="$raiz/usr/lib/x86_64-linux-gnu"     ldd "$raiz"/usr/lib/postgresql/*/bin/* 2>/dev/null | awk '/not found/ {print $1}' | sort -u
}

instalar_portatil() {
  if (detectar_bin) >/dev/null 2>&1; then
    echo "Ya hay binarios de PostgreSQL: $(detectar_bin)"; return
  fi
  if ! command -v apt-get >/dev/null || ! command -v dpkg-deb >/dev/null; then
    echo "Sin apt-get/dpkg-deb: copie binarios a $AMI_HOME/tools/pgsql y reintente" >&2; exit 1
  fi
  local version="${AMI_PG_VERSION:-16}" trabajo="$AMI_HOME/tmp/pg-debs"
  mkdir -p "$trabajo" "$AMI_HOME/tools/pg"
  echo "Descargando PostgreSQL $version (paquetes .deb, sin instalarlos en el sistema)..."
  (cd "$trabajo" && apt-get download "postgresql-$version" "postgresql-client-$version" libpq5)
  for deb in "$trabajo"/*.deb; do dpkg-deb -x "$deb" "$AMI_HOME/tools/pg"; done
  rm -f "$trabajo"/*.deb

  # Dos pasadas: una libreria descargada puede pedir otra.
  for _ in 1 2; do
    local faltan paquetes=()
    faltan="$(librerias_faltantes)"
    [[ -z "$faltan" ]] && break
    for lib in $faltan; do
      local paq; paq="$(paquete_de "$lib")"
      [[ -n "$paq" ]] && paquetes+=("$paq")
    done
    [[ ${#paquetes[@]} -eq 0 ]] && break
    echo "Faltan librerias del sistema; descargando: $(printf '%s
' "${paquetes[@]}" | sort -u | paste -sd' ')"
    (cd "$trabajo" && apt-get download $(printf '%s
' "${paquetes[@]}" | sort -u))
    for deb in "$trabajo"/*.deb; do dpkg-deb -x "$deb" "$AMI_HOME/tools/pg"; done
    rm -f "$trabajo"/*.deb
  done
  rm -rf "$trabajo"

  local pendientes; pendientes="$(librerias_faltantes)"
  if [[ -n "$pendientes" ]]; then
    echo "AVISO: siguen faltando librerias: $pendientes" >&2
  fi
  echo "PostgreSQL portatil en $(detectar_bin)"
}

if [[ "${1:-}" == "instalar" ]]; then instalar_portatil; exit 0; fi

BIN="$(detectar_bin)"
# Los binarios desempaquetados necesitan su propia libpq.
if [[ "$BIN" == "$AMI_HOME/tools/pg/"* ]]; then
  export LD_LIBRARY_PATH="$AMI_HOME/tools/pg/usr/lib/x86_64-linux-gnu${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
fi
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
# El JIT necesita librerias de LLVM que pueden no estar en la maquina; el monolito no lo usa.
jit = off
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
    echo "Uso: $0 instalar | iniciar | detener | estado | psql [args]" >&2
    exit 2
    ;;
esac
