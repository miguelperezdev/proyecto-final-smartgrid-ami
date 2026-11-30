#!/usr/bin/env bash
# Importa una muestra a ami_cod (topologia) y ami_series (historico particionado), en segundo plano con nohup.
# Uso: scripts/importar.sh --origen CARPETA [--reemplazar] [--solo-topologia]
# Corre en la PC que tiene PostgreSQL (nodo 3). Seguimiento: tail -f del log que imprime.
source "$(dirname "$0")/comun.sh"
LOG="$AMI_HOME/logs/importar-$(date +%Y%m%d-%H%M%S).log"
# El importador corre dentro de $AMI_HOME: las rutas que se pasen se vuelven absolutas antes del cd.
ARGS=(); ruta=0
for arg in "$@"; do
  if [[ $ruta == 1 ]]; then arg="$(realpath -e "$arg")"; ruta=0; fi
  if [[ $arg == --origen || $arg == --telemetria ]]; then ruta=1; fi
  ARGS+=("$arg")
done
cd "$AMI_HOME"
nohup "$JAVA" ${AMI_JAVA_OPTS:-} -jar "$(jar)" importar --config "$CONFIG" "${ARGS[@]}" > "$LOG" 2>&1 &
echo $! > "$AMI_HOME/run/importar.pid"
echo "Importacion en curso (PID $!). Seguimiento: tail -f $LOG"
