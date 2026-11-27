#!/usr/bin/env bash
# Diagnostico de solo lectura de la maquina donde se va a desplegar (PC de la U).
# No instala, no escribe fuera de la salida estandar y no necesita sudo.
set -uo pipefail

seccion() { printf '\n== %s ==\n' "$1"; }

seccion "Maquina"
hostname; uname -sr; nproc | sed 's/^/nucleos: /'; free -g | head -2; uptime

seccion "Disco en \$HOME"
df -h "$HOME" | tail -1

seccion "Java"
java -version 2>&1 | head -1 || echo "java no esta en el PATH"
ls -d "$HOME"/ami_miguel/tools/jdk* 2>/dev/null && echo "(hay un JDK portatil en ~/ami_miguel/tools)"

seccion "PostgreSQL"
for b in psql postgres pg_ctl initdb pg_config; do printf '%-10s %s\n' "$b" "$(command -v $b || echo '-')"; done
ls -d /usr/lib/postgresql/*/bin 2>/dev/null || echo "sin /usr/lib/postgresql/*/bin"
pg_isready -h localhost -p 5432 2>/dev/null || echo "nada responde en localhost:5432"

seccion "Zona horaria (PostgreSQL necesita America/Bogota)"
[[ -f /usr/share/zoneinfo/America/Bogota ]] && echo "tzdata presente" || echo "FALTA /usr/share/zoneinfo: pedir tzdata o usar el PostgreSQL del sistema"

seccion "Docker"
if command -v docker >/dev/null; then docker ps >/dev/null 2>&1 && echo "docker usable sin sudo" || echo "docker instalado pero sin permiso para esta cuenta"; else echo "docker no instalado"; fi

seccion "ZeroC Ice"
command -v slice2java || echo "slice2java no instalado (no hace falta: el jar trae Ice)"

seccion "IceStorm (solo la distribuida): hace falta 'icebox' y el servicio IceStorm de Ice 3.7"
for b in icebox icebox++11 iceboxadmin; do printf '%-12s %s\n' "$b" "$(command -v $b || echo '-')"; done
ls /usr/lib/*/libIceStormService* /usr/lib/libIceStormService* 2>/dev/null | head -2 || true

seccion "Puertos ocupados del proyecto (monolito 9000, 8080; distribuida 10100-10102, 10199, 10200, 10300, 10400, 10443; 5432)"
ss -ltn 2>/dev/null | awk 'NR==1 || /:(9000|8080|5432|101[0-9][0-9]|10199|10200|10300|10400|10443) /'

seccion "ZeroTier"
ip -4 addr 2>/dev/null | awk '/zt/ {print}' | head -5 || true
ip -4 addr 2>/dev/null | grep -A2 ': zt' | grep inet || echo "sin interfaz ZeroTier visible"

seccion "Carpeta de trabajo"
ls -la "$HOME/ami_miguel" 2>/dev/null || echo "no existe ~/ami_miguel"
ls "$HOME/ami_miguel/salida" 2>/dev/null | head || true
