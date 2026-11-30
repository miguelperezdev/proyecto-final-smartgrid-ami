#!/usr/bin/env bash
# Deja un Java 21 utilizable sin sudo. Si el java del sistema ya es 21 o mayor no hace nada;
# si no, descarga Temurin 21 (tar.gz) en $AMI_HOME/tools/jdk. Los demas scripts lo detectan solos.
set -euo pipefail
source "$(dirname "$0")/comun.sh"

version_mayor() { "$1" -version 2>&1 | awk -F'"' '/version/ {split($2, v, "."); print v[1]; exit}'; }

if command -v java >/dev/null 2>&1 && [[ "$(version_mayor java)" -ge 21 ]]; then
  echo "Java del sistema ya sirve: $(java -version 2>&1 | head -1)"
  exit 0
fi
if [[ -x "$AMI_HOME/tools/jdk/bin/java" ]]; then
  echo "JDK portatil ya instalado: $("$AMI_HOME/tools/jdk/bin/java" -version 2>&1 | head -1)"
  exit 0
fi

mkdir -p "$AMI_HOME/tools"
cd "$AMI_HOME/tools"
echo "Descargando Temurin 21 en $AMI_HOME/tools ..."
descargar "https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse" jdk21.tar.gz
CARPETA="$(tar -tzf jdk21.tar.gz | awk -F/ 'NR == 1 {print $1}')"
tar -xzf jdk21.tar.gz
rm -f jdk21.tar.gz
ln -sfn "$CARPETA" jdk
echo "Listo: $("$AMI_HOME/tools/jdk/bin/java" -version 2>&1 | head -1)"
