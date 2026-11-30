#!/usr/bin/env bash
# Dice que escenarios de una variante aun no tienen las repeticiones limpias pedidas, juntando todas sus carpetas
# de experimento desde una fecha. Limpia = estado ok, sin nota carga_alta, carga al terminar menor que el umbral y,
# en el fallo, el corte dentro de la corrida (el mismo criterio con el que analizar_experimentos.py las excluye).
#
# Uso: scripts/faltantes-experimento.sh <etiqueta> <desde AAAAMMDD-HHMMSS> <escenarios separados por coma> [repeticiones]
#   scripts/faltantes-experimento.sh distribuida-4pc 20261128-005709 nominal,rafaga,concurrencia,criticos,fallo,balance
# Imprime los escenarios incompletos separados por coma (nada si esta completo) y, por stderr, el detalle.
# Variables: AMI_HOME, AMI_EXP_CARGA_FIN_MAX (por defecto 3), AMI_DISPOSITIVOS (144 en la muestra, 720 completo).
set -euo pipefail
AMI_HOME="${AMI_HOME:-$HOME/ami_miguel}"
ETIQUETA="${1:?etiqueta}"; DESDE="${2:?desde}"; ESCENARIOS="${3:?escenarios}"; REPS="${4:-3}"
CARGA_FIN_MAX="${AMI_EXP_CARGA_FIN_MAX:-3}"

# Parametros que produce correr-experimento.sh para cada escenario.
parametros() {
  case "$1" in
    nominal)      echo "${AMI_DISPOSITIVOS:-144}dps" ;;
    rafaga)       echo "100dps 500dps 1000dps 5000dps" ;;
    concurrencia) echo "8hilos 32hilos 64hilos" ;;
    criticos)     echo "500dps" ;;
    fallo)        echo "500dps-corte10s" ;;
    balance)      echo "anual" ;;
    *) echo "Escenario desconocido: $1" >&2; exit 2 ;;
  esac
}

# Carpetas de la variante con fecha >= DESDE (el nombre empieza con la fecha, asi que se comparan como texto).
CARPETAS=()
for d in "$AMI_HOME"/experimentos/*-"$ETIQUETA"; do
  [[ -f "$d/corridas.csv" ]] || continue
  fecha="$(basename "$d" | cut -c1-15)"
  [[ ! "$fecha" < "$DESDE" ]] && CARPETAS+=("$d/corridas.csv")
done

# Una corrida de fallo solo vale si el corte (linea "detener" de eventos.txt) cayo dentro de la corrida. Las
# carpetas anteriores a esa comprobacion en correr-experimento.sh pueden traer cortes hechos antes de empezar.
corte_dentro() {
  local det
  det="$(awk '$2 == "detener" { print int($1 / 1000) }' "$1/eventos.txt" 2>/dev/null)"
  [[ -n "$det" ]] && (( det >= $2 && det <= $3 ))
}

# escenario,parametro -> repeticiones limpias
LIMPIAS="$( for c in "${CARPETAS[@]}"; do
    d="$(dirname "$c")"
    tail -n +2 "$c" | while IFS=, read -r id _ esc par _ ini fin _ _ desp est nota; do
      [[ "$est" == ok && "$nota" != *carga_alta* ]] || continue
      awk -v c="$desp" -v m="$CARGA_FIN_MAX" 'BEGIN { exit !(c + 0 < m) }' || continue
      [[ "$esc" != fallo ]] || corte_dentro "$d/$id" "$ini" "$fin" || continue
      echo "$esc,$par"
    done
  done | sort | uniq -c | awk '{ print $2 "," $1 }' )"

FALTAN=()
IFS=',' read -r -a LISTA <<< "$ESCENARIOS"
for e in "${LISTA[@]}"; do
  for p in $(parametros "$e"); do
    n="$(awk -F, -v k="$e,$p" '$1 "," $2 == k { print $3 }' <<< "$LIMPIAS")"
    echo "$ETIQUETA $e $p: ${n:-0} de $REPS limpias" >&2
    if (( ${n:-0} < REPS )); then
      [[ " ${FALTAN[*]-} " == *" $e "* ]] || FALTAN+=("$e")
    fi
  done
done
(IFS=','; echo "${FALTAN[*]-}")
