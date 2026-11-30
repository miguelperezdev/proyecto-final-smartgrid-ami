# Monolito base

Implementación de referencia para la comparación experimental (control). Es un solo proceso, con procesamiento síncrono, sin broker, sin colas, sin Observer, sin Fork/Join y sin réplicas. Cumple las mismas funciones que la arquitectura distribuida para que la comparación sea válida.

## Responsabilidades

1. Recibir datagramas R12 por **ZeroC Ice** (`IRecepcionDatagramas`, `tcp -p 9000`) y responder el ACK en la misma llamada.
2. Validar y guardar cada lectura en PostgreSQL, abrir alarmas de eventos críticos y actualizar el estado del transformador, todo en una transacción. El ACK sale **después** del `COMMIT`.
3. Exponer la consola en el puerto 8080 con **consulta periódica** (polling) del estado por zona.
4. Importar el dataset de los profesores (topología y telemetría) a PostgreSQL.
5. Calcular el balance energético mensual de forma **secuencial** (un hilo) y clasificar transformadores y circuitos críticos.
6. Validar el balance contra `balance_mensual_referencia.csv`.
7. Registrar latencia, throughput y tasa de éxito de la ingesta, y tiempo total del balance.

## Requisitos

| Dónde | Qué |
|---|---|
| Para compilar (portátil) | Java 21, Gradle 8.12 (o el wrapper `src/gradlew`) y `slice2java` de ZeroC Ice 3.7 |
| Para ejecutar (PC de la U) | Solo Java 21 y un PostgreSQL accesible. El jar trae Ice, el driver JDBC y DuckDB |

## Construcción

```bash
cd src
gradle :monolito-base:test :monolito-base:shadowJar     # o ./gradlew si hay acceso a services.gradle.org
# Resultado: monolito-base/build/libs/monolito-base-0.1.0-all.jar
```

## Base de datos

Sin `sudo`, PostgreSQL se levanta en espacio de usuario con `scripts/postgres-usuario.sh`, que crea el clúster en `~/ami_miguel/pgdata`, el usuario `ami` y las bases `ami_monolito`, `ami_series` y `ami_cod`:

```bash
AMI_PG_PUERTO=5432 scripts/postgres-usuario.sh iniciar
scripts/postgres-usuario.sh estado
scripts/postgres-usuario.sh detener
```

El socket Unix queda en una carpeta privada (`chmod 700`) y las conexiones TCP piden contraseña: en una máquina compartida ningún otro usuario entra sin clave.

Si la base no está en `localhost:5432`, se sobrescribe sin tocar el YAML:

```bash
export AMI_DB_URL=jdbc:postgresql://localhost:5433/ami_monolito
```

## Comandos

Todos se ejecutan desde `src/monolito-base` (las rutas de `config/application.yaml` son relativas a esa carpeta).

```bash
JAR=build/libs/monolito-base-0.1.0-all.jar
MUESTRA=../../data/raw/muestra_ami

# 1. Importar topología y telemetría de una muestra
java -jar $JAR importar --config config/application.yaml --origen $MUESTRA/mes_2025-01
java -jar $JAR importar --config config/application.yaml --origen $MUESTRA/anual_16_transformadores --reemplazar

#    Solo la topología, o telemetría de un archivo suelto (la muestra de desarrollo no trae CSV de topología)
java -jar $JAR importar --config config/application.yaml --origen $MUESTRA/mes_2025-01 --solo-topologia
java -jar $JAR importar --config config/application.yaml --origen $MUESTRA/mes_2025-01 \
     --telemetria ../../data/sample/dev_200k.parquet --reemplazar

# 2. Balance secuencial y validación contra la referencia
java -jar $JAR balance --config config/application.yaml --anio 2025
java -jar $JAR validar --config config/application.yaml --referencia $MUESTRA/mes_2025-01/balance_mensual_referencia.csv

# 3. Servidor: ingesta Ice en :9000 y consola en http://localhost:8080
java -jar $JAR servir --config config/application.yaml
```

| Comando | Opciones |
|---|---|
| `importar` | `--origen CARPETA` (CSV de topología y `telemetria.parquet` o `telemetria_ami_piloto.csv`), `--telemetria ARCHIVO`, `--solo-topologia`, `--reemplazar` |
| `balance` | `--anio 2025`, `--estrategia umbral\|umbral_y_alarma` |
| `validar` | `--referencia CSV`, `--corrida N` (por defecto la última), `--tolerancia 0.01` |
| `servir` | — |

La importación nunca escribe en la carpeta de origen; los temporales de DuckDB van a `tmp/duckdb` dentro del módulo.

## Estructura

```text
monolito-base/
├── build.gradle
├── config/application.yaml
├── scripts/                              PostgreSQL de usuario, despliegue, arranque y parada
└── src/main/
    ├── java/co/edu/icesi/ami/monolito/
    │   ├── Aplicacion.java               Comandos servir | importar | balance | validar
    │   ├── config/                       YAML y argumentos
    │   ├── dominio/                      Lectura, CodigoEvento, Circuito, Transformador, Medidor, Alarma,
    │   │                                 EstadoTransformador, BalanceMensual, BalanceCircuito
    │   ├── topologia/                    CatalogoTopologia (en memoria)
    │   ├── ingesta/                      RecepcionDatagramasI (servant Ice), ServicioIngesta,
    │   │                                 ValidadorDatagrama, TraductorDatagrama
    │   ├── estado/                       EstadoRed, GestorAlarmas
    │   ├── persistencia/                 BaseDatos y repositorios JDBC
    │   ├── importacion/                  ImportadorDatosPiloto, LectorTopologia, MapeoEventosDataset
    │   ├── analitica/                    CalculadorBalanceSecuencial, AcumuladorBalance, estrategias,
    │   │                                 ValidadorContraReferencia
    │   ├── consola/                      ServidorConsola (HTTP del JDK)
    │   └── metricas/                     RegistroMetricas
    └── resources/
        ├── sql/esquema-monolito.sql
        └── consola/                      index.html, app.js, estilos.css
```

El contrato está en `src/contrato/AMI.ice` y se compila con `slice2java` en cada build.

## Flujo de un datagrama

```text
Simulador --Ice enviar()--> RecepcionDatagramasI   (un hilo: Ice.ThreadPool.Server.Size = 1)
                              ValidadorDatagrama    medidor existe y pertenece al transformador, rangos
                              BEGIN
                                INSERT lectura_tiempo_real ON CONFLICT DO NOTHING   -> si ya estaba: Duplicado
                                INSERT alarma (solo LAST_GASP y TAMPER)
                                UPSERT estado_transformador
                              COMMIT
                              EstadoRed.publicar()  la consola lo ve en el siguiente polling
                          <-- Ack(Aceptado | Duplicado | Rechazado)
```

Si la base de datos falla, no hay ACK: el emisor recibe una excepción y reintenta. Si la lectura alcanzó a guardarse, el reintento recibe `Duplicado`.

## Patrones de diseño en el código

| Patrón | Clases | Qué resuelve |
|---|---|---|
| Capas (estilo) | `ingesta` → `estado` / `analitica` → `persistencia` | Cada capa usa solo la de abajo |
| Repository | `persistencia/Repositorio*` | Aísla el SQL del dominio |
| Strategy | `EstrategiaClasificacion`, `ClasificacionPorUmbral`, `ClasificacionPorUmbralYAlarma` | Cambiar el criterio de clasificación (hipótesis de `TAMPER_ALARM`) sin tocar el calculador |
| Adapter | `MapeoEventosDataset`, `TraductorDatagrama` | Traducen el dataset y los structs de Slice al dominio |
| Proxy remoto de Ice | `RecepcionDatagramasI` y el `IRecepcionDatagramasPrx` del simulador | El simulador llama como si fuera local; el mismo simulador sirve para las dos implementaciones |

Lo que **no** tiene el monolito, a propósito: broker, colas, Observer, Fork/Join y gateway. Es lo que se mide en la comparación.

## Decisiones que afectan las mediciones

| Decisión | Motivo |
|---|---|
| `Ice.ThreadPool.Server.Size = 1` | Procesamiento estrictamente síncrono. Se puede subir en el YAML para un análisis de sensibilidad |
| Balance calculado en Java recorriendo la tabla una vez, con `max_parallel_workers_per_gather = 0` | Un `GROUP BY` en SQL dejaría que PostgreSQL paralelice y la línea base dejaría de ser secuencial |
| `lectura_historica` sin índices ni partición | El balance hace un recorrido completo; el particionado por mes es de la distribuida |
| `lectura_historica` separada de `lectura_tiempo_real` | Lo que envía el simulador nunca altera el balance que se valida contra la referencia |
| Energía mensual = `MAX − MIN` de la energía acumulada | Es un acumulado, no un consumo por intervalo |

## Métricas

| Archivo (en `resultados/`) | Contenido |
|---|---|
| `monolito-datagramas-*.csv` | Una fila por datagrama: tiempo de procesamiento en el servidor (llegada → `COMMIT`) |
| `monolito-resumen-*.csv` | Una fila por intervalo: throughput, aceptados, duplicados, rechazados, errores |
| `balance.csv` | Una fila por corrida del balance: filas leídas, duración, filas/s, memoria |
| `validacion-corrida-N.csv` | Comparación fila a fila contra la referencia |

## Despliegue en la PC de la U

Paso a paso desde la sala, sin ZeroTier: [`DESPLIEGUE.md`](DESPLIEGUE.md) (paquete con `scripts/empaquetar.sh`, Java, PostgreSQL y DuckDB en espacio de usuario, y regeneración de las muestras con `scripts/preparar-muestras.sh`). Con ZeroTier, ver `scripts/` y la Parte II de `AGENTS.md` (sección D7). Resumen:

```bash
# Portátil
scripts/desplegar.sh                       # compila y copia jar, config y scripts por ZeroTier
# PC de la U
cd ~/ami_miguel/app/monolito-base
scripts/postgres-usuario.sh iniciar
scripts/iniciar.sh                         # nohup + PID en ~/ami_miguel/run
scripts/detener.sh
```
