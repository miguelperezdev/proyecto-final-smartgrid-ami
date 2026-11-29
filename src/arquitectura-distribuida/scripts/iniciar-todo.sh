#!/usr/bin/env bash
# Levanta todos los nodos en esta misma PC (modo una sola maquina): IceStorm, 3, 2, 6 (Workers), 4 y 5.
# Los puertos de los Workers deben coincidir con analitica.trabajadores del YAML (AMI_WORKERS para cambiarlos).
source "$(dirname "$0")/comun.sh"
S="$(dirname "$0")"
"$S/icestorm.sh" iniciar || echo "AVISO: sin IceStorm el dashboard no recibe avisos (use AMI_*_GESTOR_TOPICOS)"
for n in almacenamiento ingesta; do "$S/nodo.sh" "$n" iniciar; done
for p in ${AMI_WORKERS:-10310 10311}; do "$S/nodo.sh" worker iniciar "$p"; done
for n in analitica aplicacion; do "$S/nodo.sh" "$n" iniciar; done
