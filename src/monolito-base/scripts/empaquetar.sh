#!/usr/bin/env bash
# Compila y prueba en el portatil, y arma un paquete para llevar a la U sin ZeroTier (USB, correo, Drive).
# Uso: scripts/empaquetar.sh          -> src/monolito-base/build/despliegue/ami-monolito.tar.gz
# Variables: AMI_GRADLE (por defecto ./gradlew), JAVA_HOME (JDK 21)
#
# En la U:
#   mkdir -p ~/ami_miguel/app && tar -xzf ami-monolito.tar.gz -C ~/ami_miguel/app
#   cd ~/ami_miguel/app/monolito-base && cat DESPLIEGUE.md
set -euo pipefail

MODULO="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$(dirname "$MODULO")"
GRADLE="${AMI_GRADLE:-./gradlew}"
GRADLE_OPTS_JDK=()
[[ -n "${JAVA_HOME:-}" ]] && GRADLE_OPTS_JDK=(-Porg.gradle.java.installations.paths="$JAVA_HOME")

echo "Compilando y probando..."
(cd "$SRC" && $GRADLE -q "${GRADLE_OPTS_JDK[@]}" :monolito-base:test :monolito-base:shadowJar :simulador-ami:test :simulador-ami:shadowJar)

SALIDA="$MODULO/build/despliegue"
ARBOL="$SALIDA/arbol"
rm -rf "$SALIDA"
mkdir -p "$ARBOL/monolito-base/build/libs" "$ARBOL/monolito-base/config" "$ARBOL/monolito-base/scripts" \
         "$ARBOL/simulador-ami/build/libs" "$ARBOL/simulador-ami/config" "$ARBOL/simulador-ami/scripts"

cp "$MODULO"/build/libs/monolito-base-*-all.jar "$ARBOL/monolito-base/build/libs/"
cp "$MODULO"/config/*.yaml "$ARBOL/monolito-base/config/"
cp "$MODULO"/scripts/*.sh "$ARBOL/monolito-base/scripts/"
cp "$MODULO"/DESPLIEGUE.md "$ARBOL/monolito-base/"
cp "$SRC"/simulador-ami/build/libs/simulador-ami-*-all.jar "$ARBOL/simulador-ami/build/libs/"
cp "$SRC"/simulador-ami/config/*.yaml "$ARBOL/simulador-ami/config/"
cp "$SRC"/simulador-ami/scripts/* "$ARBOL/simulador-ami/scripts/"

# Fin de linea Unix y permisos de ejecucion aunque se empaquete desde Windows.
sed -i 's/\r$//' "$ARBOL"/monolito-base/scripts/*.sh "$ARBOL"/simulador-ami/scripts/*
chmod +x "$ARBOL"/monolito-base/scripts/*.sh "$ARBOL"/simulador-ami/scripts/*.sh

tar -czf "$SALIDA/ami-monolito.tar.gz" -C "$ARBOL" monolito-base simulador-ami
rm -rf "$ARBOL"
echo "Paquete listo: $SALIDA/ami-monolito.tar.gz ($(du -h "$SALIDA/ami-monolito.tar.gz" | cut -f1))"
