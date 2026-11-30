#!/usr/bin/env bash
# Ejecuta un subcomando del monolito en primer plano con el Java detectado (balance, validar, importar...).
# Uso: scripts/ejecutar.sh balance --anio 2025
#      scripts/ejecutar.sh validar --referencia ~/ami_miguel/muestras/anual_16_transformadores/balance_mensual_referencia.csv
# El --config config/application.yaml se agrega solo. Variables: AMI_HOME, AMI_JAVA, AMI_JAVA_OPTS
set -euo pipefail

MODULO="$(cd "$(dirname "$0")/.." && pwd)"
source "$(dirname "$0")/comun.sh"
[[ $# -ge 1 ]] || { echo "Uso: $0 <servir|importar|balance|validar> [opciones]" >&2; exit 2; }

SUBCOMANDO="$1"; shift
cd "$MODULO"
JAR="$(ls build/libs/monolito-base-*-all.jar | head -1)"
# shellcheck disable=SC2086
exec "$JAVA" ${AMI_JAVA_OPTS:-} -jar "$JAR" "$SUBCOMANDO" --config config/application.yaml "$@"
