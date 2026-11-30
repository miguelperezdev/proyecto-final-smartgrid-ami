#!/usr/bin/env bash
# Corre en 205m05 una tanda de reparacion que pide el supervisor (205m04).
# Uso: correr-a.sh monolith|distribuida-1pc <escenarios>     Al final escribe "CORRER_A_FIN <codigo>" en su log.
set -uo pipefail
H=$HOME/ami_miguel; SIM=$H/app/simulador-ami; DIST=$H/app/arquitectura-distribuida; MONO=$H/app/monolito-base
VARIANTE="${1:?variante}"; ESC="${2:?escenarios}"
export AMI_EXP_ESPERA_MAX_S=10800
cd "$SIM"
case "$VARIANTE" in
  monolith)
    "$DIST/scripts/detener-todo.sh" || true          # nada de la distribuida corriendo al medir el monolito
    scripts/correr-experimento.sh --target monolith --escenarios "$ESC"; rc=$?
    "$MONO/scripts/detener.sh" ;;
  distribuida-1pc)
    "$MONO/scripts/detener.sh" || true
    export AMI_EXP_INICIAR="$DIST/scripts/iniciar-todo.sh"
    export AMI_EXP_DETENER="$DIST/scripts/nodo.sh ingesta detener"
    export AMI_EXP_BALANCE="cd $H && $H/tools/jdk/bin/java -jar $(ls $DIST/build/libs/arquitectura-distribuida-*-all.jar) balance --config $DIST/config/arquitectura.yaml --anio 2025"
    "$AMI_EXP_INICIAR"
    scripts/correr-experimento.sh --target distributed --etiqueta distribuida-1pc \
      --endpoint "IRecepcionDatagramas:tcp -h localhost -p 10100" --escenarios "$ESC"; rc=$?
    "$DIST/scripts/detener-todo.sh" ;;
  *) echo "Variante desconocida: $VARIANTE"; rc=2 ;;
esac
echo "CORRER_A_FIN $rc"
