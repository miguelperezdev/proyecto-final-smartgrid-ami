#!/usr/bin/env bash
# Compila en el portatil y copia el monolito y el simulador a la PC de la U por ZeroTier.
# Uso: scripts/desplegar.sh            (destino por defecto swarch@10.147.20.65:~/ami_miguel/app)
# Variables: AMI_DESTINO (usuario@host), AMI_REMOTO (carpeta relativa al home remoto), AMI_GRADLE (gradle o ./gradlew)
set -euo pipefail

DESTINO="${AMI_DESTINO:-swarch@10.147.20.65}"
REMOTO="${AMI_REMOTO:-ami_miguel/app}"
MODULO="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$(dirname "$MODULO")"
GRADLE="${AMI_GRADLE:-gradle}"

echo "Compilando y probando..."
(cd "$SRC" && $GRADLE -q :monolito-base:test :monolito-base:shadowJar :simulador-ami:test :simulador-ami:shadowJar)

JAR_MONO="$(ls "$MODULO"/build/libs/monolito-base-*-all.jar)"
JAR_SIM="$(ls "$SRC"/simulador-ami/build/libs/simulador-ami-*-all.jar)"

echo "Copiando a $DESTINO:~/$REMOTO ..."
ssh "$DESTINO" "mkdir -p ~/$REMOTO/monolito-base/build/libs ~/$REMOTO/monolito-base/config ~/$REMOTO/monolito-base/scripts \
  ~/$REMOTO/simulador-ami/build/libs ~/$REMOTO/simulador-ami/config ~/ami_miguel/logs ~/ami_miguel/run"
scp -q "$JAR_MONO" "$DESTINO:~/$REMOTO/monolito-base/build/libs/"
scp -q "$MODULO"/config/*.yaml "$DESTINO:~/$REMOTO/monolito-base/config/"
scp -q "$MODULO"/scripts/*.sh "$DESTINO:~/$REMOTO/monolito-base/scripts/"
scp -q "$JAR_SIM" "$DESTINO:~/$REMOTO/simulador-ami/build/libs/"
scp -q "$SRC"/simulador-ami/config/*.yaml "$DESTINO:~/$REMOTO/simulador-ami/config/"
ssh "$DESTINO" "chmod +x ~/$REMOTO/monolito-base/scripts/*.sh"

echo "Listo. En la U:"
echo "  cd ~/$REMOTO/monolito-base"
echo "  scripts/postgres-usuario.sh iniciar"
echo "  scripts/importar.sh --origen <carpeta de muestra>"
echo "  scripts/iniciar.sh"
