#!/usr/bin/env bash
# Uso: scripts/nodo.sh <almacenamiento|ingesta|analitica|aplicacion|trabajador> iniciar|detener
#      scripts/nodo.sh worker iniciar|detener [puerto]   (nodo 6; puerto por defecto 10310)
# Cada PC de la U corre solo los nodos que le tocan (ver README, seccion de despliegue).
source "$(dirname "$0")/comun.sh"
nodo="${1:?nodo}"; accion="${2:-iniciar}"; puerto="${3:-10310}"
# Cada Worker es un proceso con su propio PID y log: worker-10310, worker-10311, ...
[[ "$nodo" == worker ]] && nombre="worker-$puerto" || nombre="$nodo"
case "$accion" in
  iniciar)
    case "$nodo" in
      almacenamiento) iniciar_nodo "$nodo" "$nodo" "Nodo 3 listo" ;;
      ingesta)        iniciar_nodo "$nodo" "$nodo" "Nodo 2 listo" ;;
      analitica)      iniciar_nodo "$nodo" "$nodo" "Nodo 4 (Master) listo" ;;
      aplicacion)     iniciar_nodo "$nodo" "$nodo" "Nodo 5 listo" ;;
      trabajador)     iniciar_nodo "$nodo" "$nodo" "IngestWorker remotos" ;;
      worker)         iniciar_nodo "$nombre" worker "Nodo 6 listo" --puerto "$puerto" --nombre "$nombre" ;;
      *) echo "Nodo desconocido: $nodo"; exit 2 ;;
    esac ;;
  detener) detener_nodo "$nombre" ;;
esac
