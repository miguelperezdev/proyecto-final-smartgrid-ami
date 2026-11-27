#!/usr/bin/env bash
# IceStorm (Broker) bajo IceBox. Requiere los binarios de Ice 3.7 (icebox y el servicio IceStorm).
# Uso: scripts/icestorm.sh iniciar|detener
# En una PC sin icebox y sin sudo: correr IceStorm en otra PC (por ejemplo el portatil) y apuntar
# AMI_INGESTA_ICESTORM_GESTOR_TOPICOS y AMI_APLICACION_ICESTORM_GESTOR_TOPICOS a su IP de ZeroTier.
source "$(dirname "$0")/comun.sh"
DIR="$AMI_HOME/icestorm"
case "${1:-iniciar}" in
  iniciar)
    command -v icebox >/dev/null || { echo "No se encontro 'icebox' en el PATH (ver README: opciones sin sudo)"; exit 1; }
    if vivo icestorm; then echo "IceStorm ya corre"; exit 0; fi
    mkdir -p "$DIR/db"; cp -n "$MODULO"/config/icestorm/*.cfg "$DIR"/
    cd "$DIR"
    nohup icebox --Ice.Config=icebox.cfg > "$AMI_HOME/logs/icestorm.log" 2>&1 &
    echo $! > "$AMI_HOME/run/icestorm.pid"
    sleep 3
    vivo icestorm && echo "IceStorm listo (PID $(cat "$AMI_HOME/run/icestorm.pid")), TopicManager :10101" \
      || { echo "IceStorm no arranco:"; tail -20 "$AMI_HOME/logs/icestorm.log"; exit 1; } ;;
  detener) detener_nodo icestorm ;;
esac
