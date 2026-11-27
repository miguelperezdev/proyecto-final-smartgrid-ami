# Despliegue del monolito en la PC de la U (desde la sala, sin ZeroTier)

Guía paso a paso para dejar el monolito corriendo en `swarch@205m05` (10.147.20.65) con el dataset del curso. No se necesita `sudo` ni instalar nada en el sistema: Java, PostgreSQL y DuckDB quedan en `~/ami_miguel/tools`.

Reglas de la máquina (AGENTS.md, Parte I): el dataset es de solo lectura, nada se escribe en `dataset_anual_completo/`, no se borra el archivo `s` y nunca se usa `pkill java`.

## 0. En el portátil, antes de ir

```bash
cd src
JAVA_HOME=/ruta/al/jdk-21 monolito-base/scripts/empaquetar.sh
```

Genera `src/monolito-base/build/despliegue/ami-monolito.tar.gz` (unos 75 MB: jar del monolito, jar del simulador, configuración y scripts). Cópielo a una USB o súbalo a Drive para bajarlo desde la PC de la sala.

## 1. Copiar el paquete a la U

Desde la PC de la sala (terminal):

```bash
# Si el paquete está en la USB de la misma PC: cópielo directo.
# Si está en otra PC de la sala:  scp ami-monolito.tar.gz swarch@10.147.20.65:~
ssh swarch@10.147.20.65
mkdir -p ~/ami_miguel/app ~/ami_miguel/logs
tar -xzf ~/ami-monolito.tar.gz -C ~/ami_miguel/app
cd ~/ami_miguel/app/monolito-base
chmod +x scripts/*.sh
```

## 2. Diagnóstico (solo lectura)

```bash
scripts/diagnostico-u.sh | tee ~/ami_miguel/logs/diagnostico.txt
```

Revise: versión de Java, binarios de PostgreSQL, puertos 9000/8080/5432 ocupados, espacio libre (hacen falta unos 20 GB) y carga (`uptime`).

## 3. Herramientas en espacio de usuario

```bash
scripts/preparar-java.sh                 # usa el Java del sistema si es 21+, si no baja Temurin 21
scripts/postgres-usuario.sh instalar     # solo si no hay PostgreSQL: baja los .deb y los desempaqueta
scripts/postgres-usuario.sh iniciar      # crea el cluster en ~/ami_miguel/pgdata y las bases
```

Si el puerto 5432 ya está ocupado por otro PostgreSQL de la máquina, use otro:

```bash
export AMI_PG_PUERTO=5433
export AMI_DB_URL=jdbc:postgresql://localhost:5433/ami_monolito
scripts/postgres-usuario.sh iniciar
```

(Las dos variables se pierden al cerrar la terminal; vuelva a exportarlas.)

## 4. Regenerar las muestras (unos 30–60 min, en segundo plano)

`~/ami_miguel` ya no tiene las muestras de la Parte I, así que se regeneran desde el dataset:

```bash
nohup scripts/preparar-muestras.sh todas > ~/ami_miguel/logs/muestras.log 2>&1 &
tail -f ~/ami_miguel/logs/muestras.log
```

Cada comprobación imprime `OK` o `FALLA`. Debe terminar con `Muestras listas en ~/ami_miguel/muestras`. Quedan:

| Carpeta | Contenido |
|---|---|
| `muestras/mes_2025-01/` | Enero completo, 720 identificadores (64.281.600 filas) |
| `muestras/dev_200k/` | 200.000 filas de enero |
| `muestras/anual_16_transformadores/` | 16 transformadores × 12 meses (151.372.800 filas) |

## 5. Importar y validar el balance

Importe una muestra a la vez (la tabla histórica guarda una sola).

```bash
# Año de 16 transformadores (unos 5 min en el portátil; 11 GB en PostgreSQL)
scripts/importar.sh --origen ~/ami_miguel/muestras/anual_16_transformadores --reemplazar
tail -f ~/ami_miguel/logs/importar-*.log         # esperar "Telemetria cargada"

scripts/ejecutar.sh balance --anio 2025
scripts/ejecutar.sh validar --referencia ~/ami_miguel/muestras/anual_16_transformadores/balance_mensual_referencia.csv
```

Resultado esperado: 192/192 dentro de la tolerancia, 42 transformador-mes críticos. Para enero: importar `mes_2025-01` con `--reemplazar` y validar 80/80.

## 6. Levantar el servidor y probar con el simulador

```bash
scripts/iniciar.sh                        # Ice :9000, consola :8080, PID en ~/ami_miguel/run
```

En otra terminal de la U:

```bash
cd ~/ami_miguel/app/simulador-ami
JAVA=$( [ -x ~/ami_miguel/tools/jdk/bin/java ] && echo ~/ami_miguel/tools/jdk/bin/java || echo java )
$JAVA -jar build/libs/simulador-ami-*-all.jar --config config/simulacion.yaml \
  --target monolith --topologia ~/ami_miguel/muestras/anual_16_transformadores \
  --modo nominal --duracion 60
```

La consola se ve en `http://10.147.20.65:8080` desde cualquier PC de la sala. Si no abre, el firewall bloquea el puerto: use `ssh -L 8080:localhost:8080 swarch@10.147.20.65` y abra `http://localhost:8080`.

## 7. Apagar

```bash
cd ~/ami_miguel/app/monolito-base
scripts/detener.sh
scripts/postgres-usuario.sh detener
```

## Qué anotar para el informe

Guarde `~/ami_miguel/logs/diagnostico.txt`, los logs de importación y la carpeta `~/ami_miguel/app/monolito-base/resultados/` (balance, validación y métricas). Son las cifras de la U que pide el informe; las del portátil no sirven.
