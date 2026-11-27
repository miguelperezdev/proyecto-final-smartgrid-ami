#!/usr/bin/env bash
# PostgreSQL en espacio de usuario para el nodo 3. En el repositorio delega en el script del monolito, que es el
# unico que se mantiene; desplegar.sh copia ese script encima de este en la PC remota.
# Uso: scripts/postgres-usuario.sh iniciar | detener | estado | psql [args]
exec "$(cd "$(dirname "$0")/../../monolito-base/scripts" && pwd)/postgres-usuario.sh" "$@"
