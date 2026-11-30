#!/usr/bin/env bash
# Protocolo experimental de D8 (AGENTS.md): corre los escenarios contra una implementacion, N repeticiones,
# cada corrida en su propia carpeta, y anota la carga de la maquina antes y despues.
# Es el mismo para ambas implementaciones: solo cambian el endpoint y los comandos de control.
#
# Uso (en la U):
#   scripts/correr-experimento.sh --target monolith
#   scripts/correr-experimento.sh --target monolith --escenarios rafaga,balance --repeticiones 3
#   scripts/correr-experimento.sh --target monolith --rapido          # prueba corta: 10 s y 1 repeticion
#   ... --etiqueta distribuida-4pc     nombre de la variante (carpeta y analisis); por defecto el target
#   AMI_EXP_INICIAR=... AMI_EXP_DETENER=... AMI_EXP_BALANCE=... \
#     scripts/correr-experimento.sh --target distributed --endpoint "IRecepcionDatagramas:tcp -h localhost -p 10100"
#
# Escenarios: nominal, rafaga (100, 500, 1000 y 5000 datagramas/s), concurrencia (rafaga de 5000/s con 8, 32 y 64
# hilos del simulador), criticos, fallo, balance.
# Salida: $AMI_HOME/experimentos/<fecha>-<target>/ con corridas.csv y una carpeta por corrida.
# Despues, en el portatil: python analizar_experimentos.py <carpeta> [<carpeta> ...]
#
# Variables:
#   AMI_HOME            carpeta de trabajo (por defecto ~/ami_miguel)
#   AMI_JAVA            java para el simulador (por defecto el JDK portatil o el del sistema)
#   AMI_TOPOLOGIA       carpeta de la muestra (por defecto $AMI_HOME/salida/anual_16_transformadores)
#   AMI_EXP_CARGA_MAX   carga de 1 minuto maxima para empezar una corrida (por defecto 1.5)
#   AMI_EXP_ESPERA_MAX_S   segundos maximos de espera a que la carga baje antes de cada corrida (por defecto 600)
#   AMI_EXP_CARGA_FIN_MAX  carga al terminar por encima de la cual la corrida se marca carga_alta_durante (por defecto 3)
#   AMI_EXP_CARGA_REMOTA   comando que imprime la carga de 1 minuto de otras maquinas, una por linea (despliegue
#                       en varios PC). Se usa la mayor entre esta maquina y esas.
#   AMI_EXP_INICIAR, AMI_EXP_DETENER, AMI_EXP_BALANCE
#                       comandos de control del destino. Para el monolito tienen valores por defecto.
set -euo pipefail

SIM="$(cd "$(dirname "$0")/.." && pwd)"
AMI_HOME="${AMI_HOME:-$HOME/ami_miguel}"
[[ -f "$AMI_HOME/entorno.sh" ]] && source "$AMI_HOME/entorno.sh"

# ---------------------------------------------------------------- opciones
TARGET=""; ETIQUETA=""; ENDPOINT=""; ESCENARIOS="nominal,rafaga,concurrencia,criticos,fallo,balance"; REPETICIONES=3; RAPIDO=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --target)       TARGET="$2"; shift 2 ;;
    --endpoint)     ENDPOINT="$2"; shift 2 ;;
    --etiqueta)     ETIQUETA="$2"; shift 2 ;;
    --escenarios)   ESCENARIOS="$2"; shift 2 ;;
    --repeticiones) REPETICIONES="$2"; shift 2 ;;
    --rapido)       RAPIDO=1; shift ;;
    *) echo "Opcion desconocida: $1" >&2; exit 2 ;;
  esac
done
[[ "$TARGET" == monolith || "$TARGET" == distributed ]] || { echo "Falta --target monolith|distributed" >&2; exit 2; }

DURACION=60; RAFAGAS="100 500 1000 5000"; HILOS="8 32 64"; CORTE_INICIO_S=20; CORTE_DURACION_S=10
if [[ $RAPIDO -eq 1 ]]; then
  DURACION=10; RAFAGAS="100 1000"; HILOS="8 32"; REPETICIONES=1; CORTE_INICIO_S=3; CORTE_DURACION_S=3
fi
CARGA_MAX="${AMI_EXP_CARGA_MAX:-1.5}"
CARGA_FIN_MAX="${AMI_EXP_CARGA_FIN_MAX:-3}"
TOPOLOGIA="${AMI_TOPOLOGIA:-$AMI_HOME/salida/anual_16_transformadores}"
if [[ -n "${AMI_JAVA:-}" ]]; then JAVA="$AMI_JAVA"
elif [[ -x "$AMI_HOME/tools/jdk/bin/java" ]]; then JAVA="$AMI_HOME/tools/jdk/bin/java"
else JAVA=java; fi
JAR="$(ls "$SIM"/build/libs/simulador-ami-*-all.jar | head -1)"

# Comandos de control. Para el monolito se usan sus scripts; la distribuida debe pasarlos por variables.
MONO="$(dirname "$SIM")/monolito-base"
if [[ "$TARGET" == monolith ]]; then
  INICIAR="${AMI_EXP_INICIAR:-$MONO/scripts/iniciar.sh}"
  DETENER="${AMI_EXP_DETENER:-$MONO/scripts/detener.sh}"
  BALANCE="${AMI_EXP_BALANCE:-$MONO/scripts/ejecutar.sh balance --anio 2025}"
else
  INICIAR="${AMI_EXP_INICIAR:-}"; DETENER="${AMI_EXP_DETENER:-}"; BALANCE="${AMI_EXP_BALANCE:-}"
fi

ETIQUETA="${ETIQUETA:-$TARGET}"
SALIDA="$AMI_HOME/experimentos/$(date +%Y%m%d-%H%M%S)-$ETIQUETA"
mkdir -p "$SALIDA"
CORRIDAS="$SALIDA/corridas.csv"
echo "corrida,target,escenario,parametro,repeticion,inicio,fin,duracion_s,carga_antes,carga_despues,estado,nota" > "$CORRIDAS"

marca() { echo "[$(date '+%H:%M:%S')] $*" | tee -a "$SALIDA/experimento.log"; }
carga() {
  # "|| true": con pipefail, una maquina remota que no responde (o no haber remotas) no debe tumbar el script.
  { cut -d' ' -f1 /proc/loadavg; if [[ -n "${AMI_EXP_CARGA_REMOTA:-}" ]]; then bash -c "$AMI_EXP_CARGA_REMOTA" 2>/dev/null || true; fi; } \
    | awk 'NF { if ($1 + 0 > m) m = $1 + 0 } END { printf "%.2f\n", m }'
}

# Espera hasta AMI_EXP_ESPERA_MAX_S (por defecto 10 min) a que la carga baje de CARGA_MAX.
# Devuelve 1 si no bajo (la corrida se hace igual y se marca carga_alta).
esperar_calma() {
  local i
  for i in $(seq 1 $(( ${AMI_EXP_ESPERA_MAX_S:-600} / 10 ))); do
    awk -v c="$(carga)" -v m="$CARGA_MAX" 'BEGIN { exit !(c < m) }' && return 0
    [[ $i -eq 1 ]] && marca "  carga $(carga) >= $CARGA_MAX: esperando a que la maquina se calme..."
    sleep 10
  done
  return 1
}

# Otro usuario puede empezar a cargar la maquina en plena corrida: se detecta por la carga al terminar.
carga_subio() { awk -v c="$1" -v m="$CARGA_FIN_MAX" 'BEGIN { exit !(c >= m) }'; }

destino_vivo() {
  local host puerto
  host="$(sed -E 's/.*-h ([^ ]+).*/\1/' <<< "$ENDPOINT_EFECTIVO")"
  puerto="$(sed -E 's/.*-p ([0-9]+).*/\1/' <<< "$ENDPOINT_EFECTIVO")"
  [[ "$host" == "0.0.0.0" ]] && host=localhost
  timeout 2 bash -c "echo > /dev/tcp/$host/$puerto" 2>/dev/null
}

asegurar_destino() {
  destino_vivo && return 0
  [[ -n "$INICIAR" ]] || { marca "El destino no responde y no hay AMI_EXP_INICIAR"; exit 1; }
  marca "El destino no responde: iniciando con $INICIAR"
  bash -c "$INICIAR" >> "$SALIDA/control.log" 2>&1
  sleep 2
  destino_vivo || { marca "El destino sigue sin responder; ver $SALIDA/control.log"; exit 1; }
}

# corrida ESCENARIO PARAMETRO REPETICION -- argumentos del simulador
# Corre el simulador dentro de la carpeta de la corrida (los CSV quedan en <corrida>/resultados).
corrida() {
  local esc="$1" par="$2" rep="$3"; shift 4
  local id="${esc}-${par}-r${rep}" dir="$SALIDA/${esc}-${par}-r${rep}" estado=ok nota="" antes despues t0 t1
  mkdir -p "$dir"
  esperar_calma || nota="carga_alta"
  asegurar_destino
  antes="$(carga)"; t0="$(date +%s)"
  marca "Corrida $id (carga $antes)"
  # Gancho para el escenario de fallo: el temporizador del corte debe arrancar con el simulador, no antes de la
  # espera de calma (si no, el corte cae antes de la corrida y asegurar_destino lo deshace).
  if [[ -n "${ANTES_DE_SIMULAR:-}" ]]; then "$ANTES_DE_SIMULAR"; fi
  vmstat -n 1 > "$dir/vmstat.log" 2>/dev/null & local vm=$!
  if ! (cd "$dir" && "$JAVA" -jar "$JAR" --config "$SIM/config/simulacion.yaml" --target "$TARGET" \
          --endpoint "$ENDPOINT_EFECTIVO" --topologia "$TOPOLOGIA" "$@" > simulador.log 2>&1); then
    estado=error
  fi
  kill "$vm" 2>/dev/null || true
  t1="$(date +%s)"; despues="$(carga)"
  carga_subio "$despues" && nota="${nota:+$nota;}carga_alta_durante"
  marca "  $(grep -E 'throughput' "$dir/simulador.log" | sed 's/^\[[0-9:]*\] //' || echo 'sin resumen: ver simulador.log')"
  echo "$id,$TARGET,$esc,$par,$rep,$t0,$t1,$((t1 - t0)),$antes,$despues,$estado,$nota" >> "$CORRIDAS"
  sleep 5
}

# ---------------------------------------------------------------- escenarios
ENDPOINT_EFECTIVO="${ENDPOINT:-$(awk -v t="$TARGET" '$1 == t":" {sub(/^[^"]*"/, ""); sub(/".*$/, ""); print}' "$SIM/config/simulacion.yaml")}"

# Dispositivos de la topologia (medidores de clientes + un macromedidor por transformador): en el modo nominal cada
# uno envia una vez por segundo, asi que tambien es la tasa que etiqueta la corrida (144 en la muestra, 720 completo).
contar_dispositivos() {
  local m t
  m=$(grep -c . "$TOPOLOGIA/medidores.csv"); t=$(grep -c . "$TOPOLOGIA/transformadores.csv")
  echo $(( m - 1 + t - 1 ))
}

nominal() {
  local n; n="$(contar_dispositivos)"
  for r in $(seq 1 "$REPETICIONES"); do
    corrida nominal "${n}dps" "$r" -- --modo nominal --duracion "$DURACION"
  done
}

rafaga() {
  for tasa in $RAFAGAS; do
    for r in $(seq 1 "$REPETICIONES"); do
      corrida rafaga "${tasa}dps" "$r" -- --modo rafaga --tasa "$tasa" --duracion "$DURACION"
    done
  done
}

# Cada hilo del simulador espera su ACK antes de enviar el siguiente: los hilos fijan cuantos datagramas hay en
# vuelo. Con pocos, el disco limita a las dos implementaciones por igual; con mas se ve quien aprovecha la concurrencia.
concurrencia() {
  for h in $HILOS; do
    for r in $(seq 1 "$REPETICIONES"); do
      corrida concurrencia "${h}hilos" "$r" -- --modo rafaga --tasa 5000 --duracion "$DURACION" --hilos "$h"
    done
  done
}

criticos() {
  for r in $(seq 1 "$REPETICIONES"); do
    corrida criticos 500dps "$r" -- --modo rafaga --tasa 500 --duracion "$DURACION" \
      --forzar-last-gasp 50 --forzar-tamper 50
  done
}

# Lanza en segundo plano el corte de la repeticion CORTE_REP: detiene el destino a los CORTE_INICIO_S segundos de
# empezar el simulador y lo levanta CORTE_DURACION_S despues. Lo llama corrida() justo antes del simulador.
iniciar_corte() {
  local ev="$SALIDA/fallo-r$CORTE_REP.eventos"
  (
    sleep $((CORTE_INICIO_S + 3))
    echo "$(date +%s%3N) detener" >> "$ev"
    bash -c "$DETENER" >> "$SALIDA/control.log" 2>&1
    sleep "$CORTE_DURACION_S"
    echo "$(date +%s%3N) iniciar" >> "$ev"
    if bash -c "$INICIAR" >> "$SALIDA/control.log" 2>&1; then
      echo "$(date +%s%3N) listo" >> "$ev"
    else
      echo "$(date +%s%3N) fallo_inicio" >> "$ev"
    fi
  ) &
  CORTE_PID=$!
}

# marcar_error <corrida> <motivo>: la corrida queda como error en corridas.csv (el analisis la excluye).
marcar_error() {
  awk -F, -v OFS=, -v id="$1" -v mot="$2" '$1 == id { $11 = "error"; $12 = ($12 == "" ? mot : $12 ";" mot) } 1' \
    "$CORRIDAS" > "$CORRIDAS.tmp" && mv "$CORRIDAS.tmp" "$CORRIDAS"
}

fallo() {
  [[ -n "$INICIAR" && -n "$DETENER" ]] || { marca "fallo: faltan AMI_EXP_INICIAR/AMI_EXP_DETENER; se omite"; return; }
  for r in $(seq 1 "$REPETICIONES"); do
    local id="fallo-500dps-corte${CORTE_DURACION_S}s-r$r" ini fin det
    CORTE_REP=$r; CORTE_PID=""; ANTES_DE_SIMULAR=iniciar_corte
    corrida fallo "500dps-corte${CORTE_DURACION_S}s" "$r" -- --modo rafaga --tasa 500 --duracion "$DURACION" \
      --forzar-last-gasp 20
    ANTES_DE_SIMULAR=""
    [[ -n "$CORTE_PID" ]] && { wait "$CORTE_PID" || true; }
    mv "$SALIDA/fallo-r$r.eventos" "$SALIDA/$id/eventos.txt" 2>/dev/null || true
    # Si el destino no volvio a arrancar, o el corte no cayo dentro de la corrida, la corrida no mide recuperacion.
    if grep -q fallo_inicio "$SALIDA/$id/eventos.txt" 2>/dev/null; then
      marca "  $id: el destino no volvio a arrancar tras el corte; corrida marcada error"
      marcar_error "$id" reinicio_fallido
    fi
    read -r ini fin <<< "$(awk -F, -v id="$id" '$1 == id { print $6, $7 }' "$CORRIDAS")"
    det="$(awk '$2 == "detener" { print int($1 / 1000) }' "$SALIDA/$id/eventos.txt" 2>/dev/null)"
    if [[ -z "$det" || -z "$ini" ]] || (( det < ini || det > fin )); then
      marca "  $id: el corte no cayo dentro de la corrida; corrida marcada error"
      marcar_error "$id" corte_fuera
    fi
  done
}

# Analisis anual: el tiempo lo mide este script (igual para ambas implementaciones); vmstat da CPU y memoria.
balance() {
  [[ -n "$BALANCE" ]] || { marca "balance: falta AMI_EXP_BALANCE; se omite"; return; }
  for r in $(seq 1 "$REPETICIONES"); do
    local dir="$SALIDA/balance-anual-r$r" estado=ok nota="" antes despues t0 t1 ms0 ms1
    mkdir -p "$dir"
    esperar_calma || nota="carga_alta"
    antes="$(carga)"; t0="$(date +%s)"; ms0="$(date +%s%3N)"
    marca "Corrida balance-anual-r$r (carga $antes)"
    vmstat -n 1 > "$dir/vmstat.log" 2>/dev/null & local vm=$!
    bash -c "$BALANCE" > "$dir/balance.log" 2>&1 || estado=error
    ms1="$(date +%s%3N)"
    kill "$vm" 2>/dev/null || true
    t1="$(date +%s)"; despues="$(carga)"
    carga_subio "$despues" && nota="${nota:+$nota;}carga_alta_durante"
    echo "$((ms1 - ms0))" > "$dir/duracion_ms.txt"
    marca "  balance en $(( (ms1 - ms0) / 1000 )) s ($estado)"
    echo "balance-anual-r$r,$TARGET,balance,anual,$r,$t0,$t1,$((t1 - t0)),$antes,$despues,$estado,$nota" >> "$CORRIDAS"
    sleep 5
  done
}

# ---------------------------------------------------------------- ejecucion
{
  echo "target=$TARGET"; echo "etiqueta=$ETIQUETA"; echo "endpoint=$ENDPOINT_EFECTIVO"; echo "escenarios=$ESCENARIOS"
  echo "repeticiones=$REPETICIONES"; echo "duracion_s=$DURACION"; echo "rafagas=$RAFAGAS"; echo "hilos=$HILOS"
  echo "topologia=$TOPOLOGIA"; echo "carga_max=$CARGA_MAX"; echo "carga_fin_max=$CARGA_FIN_MAX"; echo "host=$(hostname)"; echo "nucleos=$(nproc)"
  echo "memoria=$(free -g | awk '/Mem:/ {print $2 " GB"}')"; echo "inicio=$(date -Iseconds)"
} > "$SALIDA/condiciones.txt"

marca "Experimento $TARGET -> $SALIDA"
IFS=',' read -r -a LISTA <<< "$ESCENARIOS"
for e in "${LISTA[@]}"; do
  case "$e" in
    nominal|rafaga|concurrencia|criticos|fallo|balance) "$e" ;;
    *) marca "Escenario desconocido: $e" ;;
  esac
done
echo "fin=$(date -Iseconds)" >> "$SALIDA/condiciones.txt"
marca "Terminado. Copiar al portatil: scp -r swarch@10.147.20.65:$SALIDA ."
