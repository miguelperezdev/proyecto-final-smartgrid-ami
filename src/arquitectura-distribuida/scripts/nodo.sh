#!/usr/bin/env bash
# Uso: scripts/nodo.sh <almacenamiento|ingesta|analitica|aplicacion|trabajador> iniciar|detener
# Cada PC de la U corre solo los nodos que le tocan (ver README, seccion de despliegue).
source "$(dirname "$0")/comun.sh"
nodo="${1:?nodo}"; accion="${2:-iniciar}"
case "$accion" in
  iniciar)
    case "$nodo" in
      almacenamiento) iniciar_nodo "$nodo" "$nodo" "Nodo 3 listo" ;;
      ingesta)        iniciar_nodo "$nodo" "$nodo" "Nodo 2 listo" ;;
      analitica)      iniciar_nodo "$nodo" "$nodo" "Nodo 4 listo" ;;
      aplicacion)     iniciar_nodo "$nodo" "$nodo" "Nodo 5 listo" ;;
      trabajador)     iniciar_nodo "$nodo" "$nodo" "IngestWorker remotos" ;;
      *) echo "Nodo desconocido: $nodo"; exit 2 ;;
    esac ;;
  detener) detener_nodo "$nodo" ;;
esac
