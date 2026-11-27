#!/usr/bin/env bash
source "$(dirname "$0")/comun.sh"
S="$(dirname "$0")"
for n in aplicacion analitica ingesta almacenamiento; do "$S/nodo.sh" "$n" detener; done
"$S/icestorm.sh" detener
