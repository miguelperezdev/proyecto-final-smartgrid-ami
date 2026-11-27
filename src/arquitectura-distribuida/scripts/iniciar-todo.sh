#!/usr/bin/env bash
# Levanta todos los nodos en esta misma PC (modo una sola maquina): IceStorm, 3, 2, 4 y 5.
source "$(dirname "$0")/comun.sh"
S="$(dirname "$0")"
"$S/icestorm.sh" iniciar || echo "AVISO: sin IceStorm el dashboard no recibe avisos (use AMI_*_GESTOR_TOPICOS)"
for n in almacenamiento ingesta analitica aplicacion; do "$S/nodo.sh" "$n" iniciar; done
