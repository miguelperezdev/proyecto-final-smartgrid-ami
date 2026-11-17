#!/usr/bin/env bash
# Importa una muestra en segundo plano con nohup (la carga anual tarda y no debe cortarse al cerrar la terminal).
# Uso: scripts/importar.sh --origen CARPETA [--reemplazar] [--solo-topologia] [--telemetria ARCHIVO]
# Despues: tail -f del log indicado. Variables: AMI_HOME, AMI_JAVA, AMI_DB_URL
set -euo pipefail

MODULO="$(cd "$(dirname "$0")/.." && pwd)"
AMI_HOME="${AMI_HOME:-$HOME/ami_miguel}"
JAVA="${AMI_JAVA:-java}"
LOG="$AMI_HOME/logs/importar-$(date +%Y%m%d-%H%M%S).log"
mkdir -p "$AMI_HOME/logs" "$AMI_HOME/run"

cd "$MODULO"
JAR="$(ls build/libs/monolito-base-*-all.jar | head -1)"
nohup "$JAVA" -jar "$JAR" importar --config config/application.yaml "$@" > "$LOG" 2>&1 &
echo $! > "$AMI_HOME/run/importar.pid"
echo "Importacion en curso (PID $!). Seguimiento: tail -f $LOG"
