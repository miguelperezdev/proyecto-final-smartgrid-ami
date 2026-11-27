# Despliegue del monolito en la PC de la U

Guía paso a paso para dejar el monolito corriendo en `swarch@205m05` (10.147.20.65) con el dataset del curso. No se necesita `sudo` ni instalar nada en el sistema: Java, PostgreSQL y DuckDB quedan en `~/ami_miguel/tools`.

Reglas de la máquina (AGENTS.md, Parte I): el dataset es de solo lectura, nada se escribe en `dataset_anual_completo/`, no se borra el archivo `s` y nunca se usa `pkill java`. La cuenta `swarch` la comparten varios equipos: no tocar nada fuera de `~/ami_miguel`.

## 0. En el portátil

```bash
cd src
JAVA_HOME=/ruta/al/jdk-21 monolito-base/scripts/empaquetar.sh
```

Genera `src/monolito-base/build/despliegue/ami-monolito.tar.gz` (unos 75 MB: jar del monolito, jar del simulador, configuración y scripts).

## 1. Copiar el paquete a la U

**Con ZeroTier** (red `Icesi-IAsLab2`), desde el portátil:

```bash
scp src/monolito-base/build/despliegue/ami-monolito.tar.gz swarch@10.147.20.65:~/ami_miguel/
ssh swarch@10.147.20.65
```

**Desde la sala**, sin ZeroTier: lleve el paquete en USB y cópielo con `scp` a la `205m05` (por su nombre o por la IP que muestra `hostname -I` en esa máquina).

En la U:

```bash
mkdir -p ~/ami_miguel/app ~/ami_miguel/logs
tar -xzf ~/ami_miguel/ami-monolito.tar.gz -C ~/ami_miguel/app
cd ~/ami_miguel/app/monolito-base
chmod +x scripts/*.sh
```

## 2. Diagnóstico (solo lectura)

```bash
scripts/diagnostico-u.sh | tee ~/ami_miguel/logs/diagnostico.txt
```

Revise: versión de Java, binarios de PostgreSQL, `tzdata`, espacio libre (hacen falta unos 20 GB) y carga (`uptime`). Para los puertos de PostgreSQL, mire todos los ocupados, no solo el 5432:

```bash
ss -ltn | awk 'NR == 1 || /:54[0-9][0-9] /'
```

## 3. Ajustes de la máquina (`~/ami_miguel/entorno.sh`)

Todos los scripts cargan este archivo si existe, así que el puerto se configura una sola vez y no hace falta exportar nada en cada terminal. Elija un puerto que **no** aparezca en el `ss` anterior. En la `205m05`, el 5432 y el 5433 los usan otros equipos; el nuestro es el 5440:

```bash
cat > ~/ami_miguel/entorno.sh <<'EOF'
# Ajustes del despliegue en esta maquina. Lo cargan todos los scripts (comun.sh).
export AMI_PG_BIN=/usr/lib/postgresql/16/bin
export AMI_PG_PUERTO=5440
export AMI_DB_URL=jdbc:postgresql://localhost:5440/ami_monolito
# Arquitectura distribuida: mismas bases del cluster propio
export AMI_ALMACENAMIENTO_CONFIG_URL=jdbc:postgresql://localhost:5440/ami_cod
export AMI_ALMACENAMIENTO_SERIES_URL=jdbc:postgresql://localhost:5440/ami_series
export AMI_ANALITICA_SERIES_URL=jdbc:postgresql://localhost:5440/ami_series
EOF
```

Si la máquina no tiene binarios de PostgreSQL, quite la línea `AMI_PG_BIN` (el paso 4 los descarga).

## 4. Java y PostgreSQL en espacio de usuario

```bash
scripts/preparar-java.sh                 # usa el Java del sistema si es 21+; si no, baja Temurin 21
scripts/postgres-usuario.sh instalar     # solo si no hay binarios de PostgreSQL
scripts/postgres-usuario.sh iniciar      # cluster propio en ~/ami_miguel/pgdata, en el puerto de entorno.sh
```

Debe terminar con `Bases listas: ami_monolito, ami_series, ami_cod`. Si dice `Address already in use`, el puerto está ocupado: cambie `port` en `~/ami_miguel/pgdata/postgresql.conf` y los dos números de `entorno.sh`, y repita `iniciar`.

## 5. Muestras: verificar y, solo si faltan, regenerar

Las muestras viven en `~/ami_miguel/salida/` (Parte I de `AGENTS.md`). En la `205m05` ya están. Verifique los conteos en segundos:

```bash
S=~/ami_miguel/salida; D=~/ami_miguel/tools/duckdb
$D -c "SELECT COUNT(*), COUNT(DISTINCT meter_id) FROM read_parquet('$S/anual_16_transformadores/telemetria.parquet')"
$D -c "SELECT COUNT(*), COUNT(DISTINCT meter_id) FROM read_parquet('$S/mes_2025-01/telemetria.parquet')"
```

Esperado: 151.372.800 filas y 144 identificadores en la anual; 64.281.600 y 720 en enero.

Solo si alguna falta o no cuadra, regenérela (lee los 47 GB; de 30 a 60 min):

```bash
nohup scripts/preparar-muestras.sh anual > ~/ami_miguel/logs/muestras.log 2>&1 &   # o mes, dev, todas
tail -f ~/ami_miguel/logs/muestras.log
```

Cada comprobación imprime `OK` o `FALLA`. Una muestra que ya existe no se vuelve a extraer.

## 6. Importar y validar el balance

La tabla histórica guarda una sola muestra a la vez.

```bash
scripts/importar.sh --origen ~/ami_miguel/salida/anual_16_transformadores --reemplazar
tail -f ~/ami_miguel/logs/importar-*.log      # esperar "Verificacion: 144 identificadores" (unos 8 min)

scripts/ejecutar.sh balance --anio 2025
scripts/ejecutar.sh validar --referencia ~/ami_miguel/salida/anual_16_transformadores/balance_mensual_referencia.csv
```

Esperado: `VALIDACION APROBADA`, 192/192, 42 transformador-mes críticos. Para enero: importar `salida/mes_2025-01` con `--reemplazar` y validar 80/80.

Mida con la máquina tranquila: revise `uptime` antes; si la carga supera 1, hay otros usuarios trabajando y la cifra no es comparable.

## 7. Levantar el servidor y probar con el simulador

```bash
scripts/iniciar.sh                        # Ice :9000, consola :8080, PID en ~/ami_miguel/run

cd ~/ami_miguel/app/simulador-ami
JAVA=$( [ -x ~/ami_miguel/tools/jdk/bin/java ] && echo ~/ami_miguel/tools/jdk/bin/java || echo java )
$JAVA -jar build/libs/simulador-ami-*-all.jar --config config/simulacion.yaml \
  --target monolith --topologia ~/ami_miguel/salida/anual_16_transformadores \
  --modo nominal --duracion 60
```

Consola: `http://10.147.20.65:8080`. Si no abre, use un túnel: `ssh -L 8080:localhost:8080 swarch@10.147.20.65` y abra `http://localhost:8080`.

## 8. Apagar

```bash
cd ~/ami_miguel/app/monolito-base
scripts/detener.sh
scripts/postgres-usuario.sh detener
```

## Qué guardar para el informe

`~/ami_miguel/logs/diagnostico.txt`, los logs de importación y `~/ami_miguel/app/monolito-base/resultados/` (balance, validación y métricas). Las cifras del informe deben salir de aquí, no del portátil.
