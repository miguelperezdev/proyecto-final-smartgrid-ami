#!/usr/bin/env bash
# Compila en el portatil y copia la distribuida (y el simulador) a UNA PC de la U por ZeroTier.
# Uso: scripts/desplegar.sh [usuario@ip]     (por defecto swarch@10.147.20.65)
# Se repite para cada PC que vaya a correr un nodo: cada nodo se arranca despues con scripts/nodo.sh.
# Variables: AMI_REMOTO (carpeta relativa al home remoto), AMI_GRADLE (gradle o ./gradlew)
set -euo pipefail

DESTINO="${1:-${AMI_DESTINO:-swarch@10.147.20.65}}"
REMOTO="${AMI_REMOTO:-ami_miguel/app}"
MODULO="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$(dirname "$MODULO")"
GRADLE="${AMI_GRADLE:-gradle}"

echo "Compilando y probando..."
(cd "$SRC" && $GRADLE -q :arquitectura-distribuida:test :arquitectura-distribuida:shadowJar \
  :simulador-ami:shadowJar)

echo "Copiando a $DESTINO:~/$REMOTO ..."
ssh "$DESTINO" "mkdir -p ~/$REMOTO/arquitectura-distribuida/build/libs ~/$REMOTO/arquitectura-distribuida/config/icestorm \
  ~/$REMOTO/arquitectura-distribuida/scripts ~/$REMOTO/simulador-ami/build/libs ~/$REMOTO/simulador-ami/config \
  ~/ami_miguel/logs ~/ami_miguel/run ~/ami_miguel/resultados"
scp -q "$MODULO"/build/libs/arquitectura-distribuida-*-all.jar "$DESTINO:~/$REMOTO/arquitectura-distribuida/build/libs/"
scp -q "$MODULO"/config/*.yaml "$DESTINO:~/$REMOTO/arquitectura-distribuida/config/"
scp -q "$MODULO"/config/icestorm/*.cfg "$DESTINO:~/$REMOTO/arquitectura-distribuida/config/icestorm/"
scp -q "$MODULO"/scripts/*.sh "$DESTINO:~/$REMOTO/arquitectura-distribuida/scripts/"
scp -q "$SRC"/monolito-base/scripts/{postgres-usuario,bd-mantenimiento}.sh "$DESTINO:~/$REMOTO/arquitectura-distribuida/scripts/"
scp -q "$SRC"/simulador-ami/build/libs/simulador-ami-*-all.jar "$DESTINO:~/$REMOTO/simulador-ami/build/libs/"
scp -q "$SRC"/simulador-ami/config/*.yaml "$DESTINO:~/$REMOTO/simulador-ami/config/"
ssh "$DESTINO" "chmod +x ~/$REMOTO/arquitectura-distribuida/scripts/*.sh"
echo "Listo. Siguiente paso en $DESTINO: ver docs/DESPLIEGUE_DISTRIBUIDO_ZEROTIER.md"
