#!/usr/bin/env bash
# Variables comunes de los scripts del monolito. Se carga con: source "$(dirname "$0")/comun.sh"
#   AMI_HOME   carpeta de trabajo en la U (por defecto ~/ami_miguel)
#   AMI_JAVA   java a usar; si no se define se prefiere el JDK portatil de $AMI_HOME/tools/jdk

AMI_HOME="${AMI_HOME:-$HOME/ami_miguel}"

# Ajustes propios de la maquina (puerto de PostgreSQL, binarios...). No se versiona.
# Ejemplo en DESPLIEGUE.md, paso 3.
if [[ -f "$AMI_HOME/entorno.sh" ]]; then
  # shellcheck disable=SC1091
  source "$AMI_HOME/entorno.sh"
fi

# Modo mantenimiento (bd-mantenimiento.sh bloquear): mientras exista el candado no arranca nada que escriba en la
# base. Detener siempre se permite. El despliegue propio pasa AMI_MANTENIMIENTO_PROPIO=1.
case "$(basename "$0")" in
  detener*|bd-mantenimiento.sh|postgres-usuario.sh|diagnostico-u.sh|preparar-*.sh|desplegar.sh|empaquetar.sh|generar-certificados.sh) ;;
  *)
    if [[ -f "$AMI_HOME/run/mantenimiento.lock" && "${AMI_MANTENIMIENTO_PROPIO:-0}" != 1 && " $* " != *" detener "* ]]; then
      echo "DETENIDO: la base esta en mantenimiento ($(cat "$AMI_HOME/run/mantenimiento.lock"))." >&2
      echo "Consulte: scripts/bd-mantenimiento.sh estado" >&2
      exit 3
    fi ;;
esac

detectar_java() {
  if [[ -n "${AMI_JAVA:-}" ]]; then
    echo "$AMI_JAVA"
  elif [[ -x "$AMI_HOME/tools/jdk/bin/java" ]]; then
    echo "$AMI_HOME/tools/jdk/bin/java"
  else
    echo java
  fi
}

JAVA="$(detectar_java)"

# descargar URL DESTINO: usa curl o wget, lo que tenga la maquina.
descargar() {
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL -o "$2" "$1"
  elif command -v wget >/dev/null 2>&1; then
    wget -q -O "$2" "$1"
  else
    echo "No hay curl ni wget para descargar $1" >&2
    return 1
  fi
}
