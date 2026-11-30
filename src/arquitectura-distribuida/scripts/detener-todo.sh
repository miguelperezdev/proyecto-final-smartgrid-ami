#!/usr/bin/env bash
source "$(dirname "$0")/comun.sh"
S="$(dirname "$0")"
for n in aplicacion analitica; do "$S/nodo.sh" "$n" detener; done
for f in "$AMI_HOME"/run/worker-*.pid; do [[ -e "$f" ]] && "$S/nodo.sh" worker detener "$(basename "$f" .pid | sed 's/^worker-//')"; done
for n in ingesta almacenamiento; do "$S/nodo.sh" "$n" detener; done
"$S/icestorm.sh" detener
