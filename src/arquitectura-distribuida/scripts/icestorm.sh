#!/usr/bin/env bash
# IceStorm (Broker) bajo IceBox. Requiere los binarios de Ice 3.7 (icebox y el servicio IceStorm).
# Uso: scripts/icestorm.sh instalar|iniciar|detener
#   instalar: sin sudo, baja zeroc-icebox y libzeroc-icestorm3.7t64 con apt-get download y los desempaqueta en
#             $AMI_HOME/tools/ice (comun.sh lo agrega al PATH). Usa las librerias de Ice 3.7 que ya trae la maquina.
# En una PC sin Ice 3.7 en el sistema: correr IceStorm en otra PC (por ejemplo el portatil) y apuntar
# AMI_INGESTA_ICESTORM_GESTOR_TOPICOS y AMI_APLICACION_ICESTORM_GESTOR_TOPICOS a su IP de ZeroTier.
source "$(dirname "$0")/comun.sh"
DIR="$AMI_HOME/icestorm"
case "${1:-iniciar}" in
  instalar)
    if command -v icebox >/dev/null; then echo "icebox ya disponible: $(command -v icebox)"; exit 0; fi
    DEBS="$AMI_HOME/tools/ice-debs"; mkdir -p "$DEBS" "$ICE_PORTATIL"
    (cd "$DEBS" && apt-get download zeroc-icebox libzeroc-icestorm3.7t64)
    for deb in "$DEBS"/*.deb; do dpkg-deb -x "$deb" "$ICE_PORTATIL"; done
    export LD_LIBRARY_PATH="$ICE_PORTATIL/usr/lib/x86_64-linux-gnu${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    faltan="$(ldd "$ICE_PORTATIL/usr/bin/icebox" "$ICE_PORTATIL"/usr/lib/x86_64-linux-gnu/libIceStormService.so.37 \
              | awk '/not found/ {print $1}' | sort -u)"
    if [[ -n "$faltan" ]]; then echo "Faltan librerias de Ice en la maquina: $faltan"; exit 1; fi
    echo "IceBox $("$ICE_PORTATIL/usr/bin/icebox" --version 2>&1) listo en $ICE_PORTATIL" ;;
  iniciar)
    command -v icebox >/dev/null || { echo "No se encontro 'icebox'; ejecute: scripts/icestorm.sh instalar"; exit 1; }
    if vivo icestorm; then echo "IceStorm ya corre"; exit 0; fi
    mkdir -p "$DIR/db"
    for cfg in "$MODULO"/config/icestorm/*.cfg; do [[ -f "$DIR/$(basename "$cfg")" ]] || cp "$cfg" "$DIR"/; done
    cd "$DIR"
    nohup icebox --Ice.Config=icebox.cfg > "$AMI_HOME/logs/icestorm.log" 2>&1 &
    echo $! > "$AMI_HOME/run/icestorm.pid"
    sleep 3
    vivo icestorm && echo "IceStorm listo (PID $(cat "$AMI_HOME/run/icestorm.pid")), TopicManager :10101" \
      || { echo "IceStorm no arranco:"; tail -20 "$AMI_HOME/logs/icestorm.log"; exit 1; } ;;
  detener) detener_nodo icestorm ;;
  *) echo "Uso: $0 instalar|iniciar|detener"; exit 2 ;;
esac
