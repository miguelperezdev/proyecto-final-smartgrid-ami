#!/usr/bin/env bash
# Verificacion y bloqueo del cluster PostgreSQL propio antes de un despliegue.
#
# Uso: scripts/bd-mantenimiento.sh verificar      espera hasta que nadie use la base (o falla con el motivo)
#      scripts/bd-mantenimiento.sh bloquear "motivo"  verifica, entra en mantenimiento y vuelve a verificar
#      scripts/bd-mantenimiento.sh desbloquear    sale del mantenimiento
#      scripts/bd-mantenimiento.sh estado         muestra el bloqueo y la actividad actual, sin esperar
#
# Variables: AMI_ESPERA_BD_S (plazo maximo de espera, 600 s), AMI_INTERVALO_BD_S (15 s).
# Codigos de salida: 0 seguro, 1 no seguro (se informa el motivo), 2 error de uso o de conexion.
#
# Que se comprueba (en el motor y en la maquina, no solo si el servidor responde):
#   1. Sesiones de cliente en cualquier estado (activa, inactiva, "idle in transaction") salvo la propia.
#   2. Transacciones preparadas (2PC) pendientes.
#   3. Replicacion o envio de WAL en curso.
#   4. Mantenimiento en curso: VACUUM/autovacuum, CREATE INDEX, COPY, CLUSTER.
#   5. Procesos del proyecto vivos segun $AMI_HOME/run/*.pid (nodos, monolito, importador, orquestadores).
#   6. Procesos de la maquina que ejecutan los jar del proyecto (de cualquier carpeta o companero).
#   7. Otro mantenimiento en curso (archivo de bloqueo ajeno).
#
# Bloqueo: archivo $AMI_HOME/run/mantenimiento.lock + ALTER ROLE ami NOLOGIN (todas las aplicaciones entran como
# ami). El cluster solo escucha en localhost, asi que ningun otro computador puede conectarse. Limitacion: el
# superusuario swarch (cuenta compartida) no queda bloqueado; por eso se verifica tambien despues de bloquear.
set -euo pipefail
source "$(dirname "$0")/comun.sh"

PUERTO="${AMI_PG_PUERTO:-5440}"
BIN="${AMI_PG_BIN:-/usr/lib/postgresql/16/bin}"
[[ -x "$BIN/psql" ]] || BIN="$AMI_HOME/tools/pgsql/bin"
SOCKET="$AMI_HOME/run"
CANDADO="$AMI_HOME/run/mantenimiento.lock"
ESPERA="${AMI_ESPERA_BD_S:-600}"
INTERVALO="${AMI_INTERVALO_BD_S:-15}"
export PGAPPNAME=ami-mantenimiento

sql() { "$BIN/psql" -X -h "$SOCKET" -p "$PUERTO" -d postgres -At -v ON_ERROR_STOP=1 -c "$1"; }

# Imprime una linea por cada motivo que impide declarar la base segura. Sin salida = segura.
problemas() {
  local filas
  filas="$(sql "SELECT format('sesion pid %s de %s en %s desde %s, estado %s, transaccion abierta hace %s: %s',
                  pid, usename, datname, coalesce(client_addr::text, 'socket local'), state,
                  coalesce(date_trunc('second', now() - xact_start)::text, '-'), left(regexp_replace(query, '\s+', ' ', 'g'), 80))
                FROM pg_stat_activity
                WHERE backend_type = 'client backend' AND pid <> pg_backend_pid()
                  AND coalesce(application_name, '') <> 'ami-mantenimiento'")" || return 2
  [[ -n "$filas" ]] && echo "$filas"
  filas="$(sql "SELECT format('transaccion preparada %s de %s en %s', gid, owner, database) FROM pg_prepared_xacts")"
  [[ -n "$filas" ]] && echo "$filas"
  filas="$(sql "SELECT format('replicacion o envio de WAL activo: pid %s (%s)', pid, backend_type)
                FROM pg_stat_activity WHERE backend_type IN ('walsender', 'walreceiver')")"
  [[ -n "$filas" ]] && echo "$filas"
  filas="$(sql "SELECT format('mantenimiento en curso: %s sobre %s (pid %s)', c, rel, pid) FROM (
                  SELECT 'VACUUM' c, relid::regclass::text rel, pid FROM pg_stat_progress_vacuum
                  UNION ALL SELECT 'CREATE INDEX', relid::regclass::text, pid FROM pg_stat_progress_create_index
                  UNION ALL SELECT 'COPY', relid::regclass::text, pid FROM pg_stat_progress_copy
                  UNION ALL SELECT 'CLUSTER', relid::regclass::text, pid FROM pg_stat_progress_cluster) t")"
  [[ -n "$filas" ]] && echo "$filas"
  local f p
  for f in "$AMI_HOME"/run/*.pid; do
    [[ -e "$f" ]] || continue
    p="$(cat "$f")"
    kill -0 "$p" 2>/dev/null && echo "proceso del proyecto vivo: $(basename "$f" .pid) (PID $p)"
  done
  ps -eo pid=,user=,args= | grep -E '(monolito-base|arquitectura-distribuida|simulador-ami)-[^ ]*-all\.jar' \
    | grep -v -e grep -e "$$" | sed 's/^ */proceso java del proyecto: PID /' | cut -c1-200 || true
  if [[ -f "$CANDADO" && "${AMI_MANTENIMIENTO_PROPIO:-0}" != 1 ]]; then
    echo "hay otro mantenimiento en curso: $(tr '\n' ' ' < "$CANDADO")"
  fi
  return 0
}

# Espera hasta que no haya problemas; falla al vencer el plazo.
esperar_libre() {
  local limite=$(( $(date +%s) + ESPERA )) salida
  while true; do
    salida="$(problemas)" || { echo "ERROR: no se pudo consultar PostgreSQL en el puerto $PUERTO" >&2; return 2; }
    if [[ -z "$salida" ]]; then return 0; fi
    echo "[$(date +%H:%M:%S)] La base NO esta libre:"; echo "$salida" | sed 's/^/  - /'
    if (( $(date +%s) >= limite )); then
      echo "DETENIDO: la base sigue en uso tras ${ESPERA} s. No se despliega. Revise los procesos de arriba."
      return 1
    fi
    echo "  Reviso de nuevo en ${INTERVALO} s (plazo restante $(( limite - $(date +%s) )) s)"
    sleep "$INTERVALO"
  done
}

desbloquear() {
  sql "ALTER ROLE ami LOGIN" >/dev/null
  rm -f "$CANDADO"
  echo "Mantenimiento terminado: el rol ami puede volver a conectarse."
}

accion="${1:-estado}"
case "$accion" in
  verificar)
    sql "SELECT 1" >/dev/null || { echo "ERROR: PostgreSQL no responde en el puerto $PUERTO" >&2; exit 2; }
    esperar_libre && echo "OK: nadie usa la base (comprobado en el motor y en los procesos)." ;;
  bloquear)
    motivo="${2:-despliegue}"
    sql "SELECT 1" >/dev/null || { echo "ERROR: PostgreSQL no responde en el puerto $PUERTO" >&2; exit 2; }
    esperar_libre || exit $?
    if ! ( set -o noclobber; printf 'usuario=%s origen=%s fecha=%s motivo=%s\n' "$USER" \
           "${SSH_CLIENT%% *}" "$(date '+%F %T')" "$motivo" > "$CANDADO" ) 2>/dev/null; then
      echo "DETENIDO: otro mantenimiento empezo al mismo tiempo: $(cat "$CANDADO")"; exit 1
    fi
    sql "ALTER ROLE ami NOLOGIN" >/dev/null
    # Una sesion pudo abrirse entre la verificacion y el bloqueo: se verifica de nuevo con el candado puesto.
    if ! AMI_MANTENIMIENTO_PROPIO=1 esperar_libre; then
      desbloquear; echo "DETENIDO: no se pudo dejar la base en estado seguro; se deshizo el bloqueo."; exit 1
    fi
    sql "CHECKPOINT" >/dev/null
    echo "BLOQUEADA: rol ami sin acceso, sin sesiones ni transacciones abiertas, CHECKPOINT hecho."
    echo "Candado: $(cat "$CANDADO")" ;;
  desbloquear) desbloquear ;;
  estado)
    [[ -f "$CANDADO" ]] && echo "Candado: $(cat "$CANDADO")" || echo "Sin candado de mantenimiento."
    echo "Rol ami puede conectarse: $(sql "SELECT rolcanlogin FROM pg_roles WHERE rolname = 'ami'")"
    salida="$(AMI_MANTENIMIENTO_PROPIO=1 problemas)"
    [[ -z "$salida" ]] && echo "Actividad: ninguna." || { echo "Actividad:"; echo "$salida" | sed 's/^/  - /'; } ;;
  *) echo "Uso: $0 verificar | bloquear [motivo] | desbloquear | estado" >&2; exit 2 ;;
esac
