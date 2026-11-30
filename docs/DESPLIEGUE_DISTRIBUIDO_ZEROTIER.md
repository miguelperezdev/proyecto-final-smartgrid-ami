# Despliegue de la arquitectura distribuida en las PC de la U (ZeroTier) y ejecución de las pruebas

Guía para repetir el montaje, las pruebas y los experimentos desde cero. Cubre las dos implementaciones, porque la comparación exige las mismas condiciones. Todo se ejecuta sin `sudo`, con puertos mayores que 1024 y sin escribir en `dataset_anual_completo/` (reglas duras de `AGENTS.md`).

Convenciones: `PORTATIL` es tu equipo (compila y lanza clientes), `U1`, `U2`, ... son las PC de la universidad. Todas están en la red ZeroTier; `<IP_ZT_x>` es la IP ZeroTier de cada una (`ip -4 addr | grep -A2 zt`). La PC conocida es `swarch@10.147.20.65`.

## 1. Qué corre en qué PC

El diagrama tiene 6 nodos más los clientes: N4 es el Master analítico y N6 son los Workers {1..N}. Se puede montar de dos maneras; los scripts son los mismos.

| Variante | Cuándo usarla | Reparto |
|---|---|---|
| A. Todo en una PC | Si la U solo da una PC (pendiente P6 de `AGENTS.md`) | U1: PostgreSQL, IceStorm, nodos 3, 2, 6 (dos Workers, puertos 10310 y 10311), 4 y 5. PORTATIL: simulador y clientes (o simulador en U1 con la limitación documentada) |
| B. Una PC por rol | Si hay más PC en la misma red local | U1: N3 + PostgreSQL. U2: N2 + IceStorm. U3: N4 y N5. U4 (o U3): N6, un Worker por PC. PORTATIL o U4: N1 (simulador) y clientes |

Para comparar con el monolito, el monolito va en la misma PC (o en una PC equivalente) y se reutiliza el mismo simulador. Mientras se mide una implementación, la otra debe estar detenida.

## 2. Requisitos y diagnóstico de cada PC de la U (solo lectura)

En PORTATIL: Java 21, Gradle 8.12, `ssh` y `scp`, y ZeroTier unido a la red de la U. En cada U solo hace falta **Java 21** (si falta, un JDK portátil en `~/ami_miguel/tools/jdk`) y, donde corra el nodo 3, **PostgreSQL** (clúster de usuario con `postgres-usuario.sh`).

```bash
# desde PORTATIL, para cada PC
ssh swarch@<IP_ZT_U1> 'bash -s' < src/monolito-base/scripts/diagnostico-u.sh
```

Los scripts cargan `~/ami_miguel/entorno.sh` (el mismo del monolito) y usan el Java 21 de `~/ami_miguel/tools/jdk` si existe; en la `205m05` el Java del sistema es 17. Para el clúster propio en el puerto 5440, `entorno.sh` agrega `AMI_ALMACENAMIENTO_CONFIG_URL`, `AMI_ALMACENAMIENTO_SERIES_URL` y `AMI_ANALITICA_SERIES_URL` (ver `src/monolito-base/DESPLIEGUE.md`, paso 3).

Revisar: Java 21, binarios de PostgreSQL, **`icebox`** (IceStorm), espacio libre (la muestra anual ocupa 11 GB en PostgreSQL; la importación y el balance usan además espacio temporal), puertos libres y la interfaz ZeroTier.

### IceStorm en la U (la decisión que hay que tomar con el diagnóstico)

El diagrama pone IceStorm bajo IceBox en el nodo 2. IceStorm es C++ (no viene en Maven). En la `205m05` (diagnóstico del 2026-11-27) están las librerías de Ice 3.7.10 pero no el programa `icebox` ni el servicio IceStorm; `scripts/icestorm.sh instalar` los baja con `apt-get download` y los desempaqueta en `~/ami_miguel/tools/ice`, sin `sudo` (probado: TopicManager en 10101 y Publish en 10102, crear y borrar un tópico desde el portátil por ZeroTier). Opciones, en orden de preferencia:

| # | Opción | Cuándo |
|---|---|---|
| 1 | `icebox` en la PC, del sistema o de `scripts/icestorm.sh instalar` | La máquina tiene las librerías de Ice 3.7 (`libIce.so.37`). En la `205m05`: `scripts/icestorm.sh instalar` una vez y luego `scripts/icestorm.sh iniciar` |
| 2 | Pedir al administrador de la U que instale `zeroc-icebox` y `libzeroc-icestorm3.7t64` | Si la PC no tiene las librerías de Ice 3.7 |
| 3 | Correr IceStorm en el PORTATIL (que ya lo tiene) y apuntar los nodos 2 y 5 a su IP ZeroTier | Plan B seguro. Solo afecta al canal de avisos hacia el dashboard; el ACK de la ingesta no pasa por IceStorm |
| 4 | Sin IceStorm | El sistema funciona degradado: el nodo 5 resincroniza el estado con la base cada `refresco_estado_s` (30 s por defecto; bajar a 2 en la configuración) y reenvía los cambios a los dashboards. Se pierde el Observer en tiempo real, que hay que decir en la sustentación |

Para la opción 3, en PORTATIL (y con la IP ZeroTier del portátil en el archivo de configuración de IceStorm, ver abajo):

```bash
cd src/arquitectura-distribuida
scripts/icestorm.sh iniciar                    # usa ~/ami_miguel/icestorm/*.cfg (endpoints 0.0.0.0)
```

Y en los nodos 2 y 5 de la U se exportan:

```bash
export AMI_INGESTA_ICESTORM_GESTOR_TOPICOS="AMI/TopicManager:tcp -h <IP_ZT_PORTATIL> -p 10101"
export AMI_APLICACION_ICESTORM_GESTOR_TOPICOS="AMI/TopicManager:tcp -h <IP_ZT_PORTATIL> -p 10101"
```

IceStorm publica en `IceStorm.Publish.Endpoints` (`0.0.0.0`, que Ice expande a las interfaces locales, ZeroTier incluida), así que normalmente no hace falta nada más. Si el nodo 2 no logra publicar, fijar en `~/ami_miguel/icestorm/icestorm.cfg` `IceStorm.Publish.PublishedEndpoints=tcp -h <IP_ZT_PORTATIL> -p 10102` y `IceStorm.TopicManager.PublishedEndpoints=tcp -h <IP_ZT_PORTATIL> -p 10101`. Ese archivo se copia del repositorio solo la primera vez (`cp -n`): si se cambia `config/icestorm/*.cfg`, borrar la copia.

## 2b. Verificar y bloquear la base antes de desplegar (obligatorio)

No se despliega sobre una base que otro proceso esté usando. `scripts/bd-mantenimiento.sh` (en `monolito-base/scripts` y copiado a `arquitectura-distribuida/scripts`) hace la verificación en el motor y en los procesos, no solo si el servidor responde:

| Comprobación | Cómo |
|---|---|
| Sesiones de cliente en cualquier estado, incluida `idle in transaction` | `pg_stat_activity` |
| Transacciones preparadas, replicación, VACUUM, COPY o CREATE INDEX en curso | `pg_prepared_xacts`, `walsender`, `pg_stat_progress_*` |
| Procesos del proyecto vivos | PID de `$AMI_HOME/run/*.pid` |
| `java` que ejecute cualquier jar del proyecto, desde cualquier carpeta | `ps` |
| Otro mantenimiento en curso | archivo `$AMI_HOME/run/mantenimiento.lock` |

```bash
cd ~/ami_miguel/app/monolito-base
scripts/bd-mantenimiento.sh estado                       # solo lectura
scripts/bd-mantenimiento.sh bloquear "redespliegue"      # espera hasta 600 s a que se libere; si no, se detiene
# ... respaldo, limpieza y copia de los jar ...
/usr/lib/postgresql/16/bin/psql -h ~/ami_miguel/run -p 5440 -d postgres -c "ALTER ROLE ami LOGIN"   # para arrancar lo propio
export AMI_MANTENIMIENTO_PROPIO=1                        # nuestros scripts arrancan aunque exista el candado
# ... arrancar y validar ...
scripts/bd-mantenimiento.sh desbloquear                  # al terminar
```

`bloquear` crea el candado, quita el acceso al rol `ami` (todas las aplicaciones entran con él), vuelve a verificar y hace `CHECKPOINT`; si no logra un estado seguro, deshace el bloqueo y sale con código 1. Mientras exista el candado, `comun.sh` de los dos sistemas se niega a arrancar cualquier cosa que escriba en la base (detener sí se permite), aunque la lance otro miembro del equipo. El cluster escucha solo en `localhost`, así que ningún otro computador puede conectarse. Limitación: el superusuario `swarch` (cuenta compartida) no queda bloqueado; por eso se verifica también después de bloquear. Variables: `AMI_ESPERA_BD_S` (600) y `AMI_INTERVALO_BD_S` (15).

Antes de limpiar, respaldar: `pg_dump -Fc` de `lectura_tiempo_real`, `alarma`, `corrida_balance`, `balance_mensual`, `balance_circuito` y `estado_transformador` de cada base, y mover (no borrar) `datos/cola/*.log`, `app/simulador-ami/datos/emisor/criticos-*` y `datos/columnar`. La cola y el emisor se reenvían a la base al arrancar, así que también son datos sucios.

## 3. Compilar y copiar (desde PORTATIL)

El jar se compila en PORTATIL (en la U no se instala nada) y se copia a cada PC.

```bash
cd src/arquitectura-distribuida
scripts/desplegar.sh swarch@<IP_ZT_U1>          # compila, corre las pruebas y copia a ~/ami_miguel/app
scripts/desplegar.sh swarch@<IP_ZT_U2>          # una vez por PC de la variante B
# monolito (solo para la comparación)
cd ../monolito-base && scripts/desplegar.sh
```

`desplegar.sh` copia jar, YAML, scripts y el simulador. Si Gradle no puede bajar dependencias, ejecutarlo con red.

## 4. Certificados SSL del gateway (una vez, en la PC del nodo 5)

IceSSL exige que el certificado del servidor se encadene a una CA de confianza. El script crea una CA propia y el certificado del gateway con las IP que se indiquen:

```bash
ssh swarch@<IP_ZT_U3>
export AMI_HOME=$HOME/ami_miguel
~/ami_miguel/app/arquitectura-distribuida/scripts/generar-certificados.sh <IP_ZT_U3>
# quedan en ~/ami_miguel/certificados/{servidor,confianza,ca}.p12, que es donde los nodos los buscan
```

`servidor.p12` se queda en el nodo 5. `confianza.p12` va al nodo 5 y a **cada cliente** (dashboard, terminal, tercero). En el cliente se copia a una carpeta `certificados/` y el cliente se ejecuta desde la carpeta que la contiene:

```bash
# en PORTATIL
mkdir -p ~/ami_miguel/certificados
scp swarch@<IP_ZT_U3>:ami_miguel/certificados/confianza.p12 ~/ami_miguel/certificados/
```

Guardar `ca.p12` aparte (no se sube a Git). La clave por defecto es `ami-clave-ssl`; se cambia con `AMI_SSL_CLAVE` al generar y con la misma variable al ejecutar nodos y clientes.

## 5. PostgreSQL y datos (en la PC del nodo 3)

```bash
cd ~/ami_miguel/app/arquitectura-distribuida
export AMI_HOME=$HOME/ami_miguel
scripts/postgres-usuario.sh iniciar             # clúster de usuario, usuario ami, bases ami_cod y ami_series
scripts/importar.sh --origen ~/ami_miguel/salida/anual_16_transformadores --reemplazar
tail -f ~/ami_miguel/logs/importar-*.log
```

Si el clúster usa otro puerto (por ejemplo 5433 si el 5432 está ocupado), exportar `AMI_ALMACENAMIENTO_CONFIG_URL`, `AMI_ALMACENAMIENTO_SERIES_URL` y `AMI_ANALITICA_SERIES_URL` con `jdbc:postgresql://localhost:5433/...` antes de importar y de arrancar los nodos 3 y 4.

Verificar los conteos de la sección de muestras de `AGENTS.md` (el importador los imprime): 151.372.800 filas, 1.051.200 por identificador, 16.819.200 de macromedidores, 134.553.600 de clientes. La importación del portátil tardó 311 s; el DuckDB usa `directorio_temporal` (`tmp/duckdb` dentro de `~/ami_miguel`), nunca el dataset de la universidad. Si la muestra no está en la U: `scp -r data/raw/muestra_ami/anual_16_transformadores swarch@<IP>:~/ami_miguel/salida/`.

### Almacén columnar (en la PC de cada Worker, nodo 6, después de cada importación)

Con el nodo 3 y PostgreSQL arriba:

```bash
export AMI_HOME=$HOME/ami_miguel && cd $AMI_HOME     # en disco: comprobar con df -T .
java -jar app/arquitectura-distribuida/build/libs/arquitectura-distribuida-*-all.jar columnar \
  --config app/arquitectura-distribuida/config/arquitectura.yaml --anio 2025
```

Lee el histórico por `IDataReader` del nodo 3. Tarda 17 a 18 s en el portátil y 93 s en la `205m05` (2026-11-29, con la máquina cargada), y deja 1,3 GB en `~/ami_miguel/datos/columnar`. Si falta o está desactualizado, el Worker lee del nodo 3 (mucho más lento) y lo avisa en el log: **revisar que el log del Worker diga `fuente columnar`**. La construcción no se retoma: si falla, vuelve a empezar y no deja un almacén válido a medias (el manifiesto se escribe al final). Con la máquina cargada, usar `AMI_WORKER_COLUMNAR_HILOS_CONSTRUCCION=2`.

## 6. Arrancar la distribuida

Variante A (todo en U1):

```bash
cd ~/ami_miguel/app/arquitectura-distribuida
export AMI_HOME=$HOME/ami_miguel
scripts/iniciar-todo.sh        # IceStorm, nodo 3, nodo 2, Workers 10310 y 10311 (nodo 6), nodo 4 y nodo 5
# Un Worker suelto: scripts/nodo.sh worker iniciar 10312 (el puerto debe estar en analitica.trabajadores)
```

Variante B: en cada PC, con el host del nodo del que depende (los valores por defecto asumen `localhost`):

```bash
# U2 (N2): necesita N3 e IceStorm
export AMI_INGESTA_CONFIG_STORE="IConfigStore:tcp -h <IP_ZT_U1> -p 10200"
export AMI_INGESTA_TIME_SERIES_STORE="ITimeSeriesStore:tcp -h <IP_ZT_U1> -p 10200"
scripts/icestorm.sh iniciar && scripts/nodo.sh ingesta iniciar

# U3 (N4 y N5): necesitan N3, N2 y N4
export AMI_ANALITICA_CONFIG_STORE="IConfigStore:tcp -h <IP_ZT_U1> -p 10200"
export AMI_ANALITICA_TIME_SERIES_STORE="ITimeSeriesStore:tcp -h <IP_ZT_U1> -p 10200"
export AMI_ANALITICA_SERIES_URL="jdbc:postgresql://<IP_ZT_U1>:5432/ami_series"   # solo si PostgreSQL acepta TCP de U3
export AMI_APLICACION_CONFIG_STORE=$AMI_ANALITICA_CONFIG_STORE
export AMI_APLICACION_TIME_SERIES_STORE=$AMI_ANALITICA_TIME_SERIES_STORE
export AMI_APLICACION_INGESTA="IRecepcionDatagramas:tcp -h <IP_ZT_U2> -p 10100"
export AMI_APLICACION_PROCESADOR="IEventProcessor:tcp -h <IP_ZT_U2> -p 10100"
export AMI_APLICACION_ANALITICA="ILossAnalytics:tcp -h localhost -p 10300"
export AMI_APLICACION_NOTIFICADOR_PUBLICADO="tcp -h <IP_ZT_U3> -p 10400"   # alcanzable desde IceStorm
scripts/nodo.sh analitica iniciar && scripts/nodo.sh aplicacion iniciar
```

PostgreSQL escucha solo en `localhost` y así debe quedarse: solo el nodo 3 abre conexiones JDBC. Los Workers (nodo 6) leen el histórico por `IDataReader` (Ice, puerto 10200), tanto para construir su almacén columnar como con `worker.fuente: remota`, así que pueden correr en otra PC sin abrir PostgreSQL a la red. Construir el columnar trae el año completo por ZeroTier una vez por PC; después cada Worker lee de su copia local.

Orden de arranque: PostgreSQL, nodo 3, IceStorm, nodo 2, Workers (nodo 6), nodo 4, nodo 5. En la variante B, cada Worker apunta al nodo 3 con `AMI_WORKER_DATA_READER="IDataReader:tcp -h <IP_ZT_U1> -p 10200"`, y `analitica.trabajadores` y `analitica.colector_publicado` del YAML del Master llevan las IP ZeroTier de los Workers y del Master. Cada nodo espera hasta 60 s a sus dependencias (`espera_dependencias_s`). Detener con `scripts/detener-todo.sh` o `scripts/nodo.sh <nodo> detener`: usan el PID guardado en `~/ami_miguel/run`, nunca `pkill java` (máquina compartida).

Comprobación desde PORTATIL (los puertos deben conectar por ZeroTier):

```bash
for p in 10100 10200 10300 10443 10101; do nc -vz <IP_ZT_Ux> $p; done
```

Si un puerto no conecta, hay firewall en la U y no se abre sin `sudo`: correr ese cliente en la misma PC o usar un túnel `ssh -L`.

## 7. Pruebas

### 7.1 Pruebas unitarias (PORTATIL)

```bash
cd src && gradle test        # 78 pruebas: 24 del monolito, 10 del simulador y 44 de la distribuida
```

La distribuida cubre: cola durable (confirmar, recuperación tras reinicio, cola de muertos, plazo vencido), Master/Worker frente a resultado esperado, sin cambio con distinto número de Workers o tamaño de tarea con un Worker que rechaza tareas y reasignación por plazo si un Worker no responde, almacén columnar idéntico al origen y rechazo de archivos truncados, autenticación y zonas, excepciones tipadas a través de Ice, nombres de evento de la terminal, acumulador de balance, validador contra la referencia, mapeo de eventos y lector de CSV.

### 7.2 Balance anual y validación (Master y Workers)

Con los nodos 3, 6 y 4 arriba (el Master reparte 12 tareas entre los Workers, que leen su copia columnar):

```bash
export AMI_HOME=$HOME/ami_miguel && cd $AMI_HOME
JAR=$(ls app/arquitectura-distribuida/build/libs/arquitectura-distribuida-*-all.jar)
CFG=app/arquitectura-distribuida/config/arquitectura.yaml
java -jar $JAR balance --config $CFG --anio 2025
java -jar $JAR validar --config $CFG --referencia salida/anual_16_transformadores/balance_mensual_referencia.csv
```

El mismo balance se puede lanzar por el gateway con el rol `ADMIN` (así lo haría el COD):

```bash
java -jar $JAR cliente --config $CFG --usuario admin --clave admin123 --ejecutar-balance
```

Resultado esperado: 192 filas, 192 correctas (tolerancia 0,01 %), 42 transformador-mes críticos. El resumen queda en `resultados/balance-distribuida.csv` (columnas `...,criticos,workers,detalle`; `detalle` dice cuántas tareas hubo y cuántas se reasignaron). Si el archivo viene de una versión anterior, tiene otra cabecera: moverlo antes de medir para que se cree uno nuevo. Para la comparación, correr el balance del monolito en las mismas condiciones (`java -jar monolito-base-*-all.jar balance --anio 2025`, que registra en la tabla `corrida_balance` y en su propio `resultados/balance.csv`). Repetir 3 veces cada uno, con la tabla en caché y también tras descartar la caché si se puede, y reportar media y desviación. Medidas de referencia: en la U el 2026-11-29 (máquina cargada, no comparables), monolito 330 s y distribuida con 2 Workers 0,7 s; en el portátil, con la versión Fork/Join anterior, distribuida 0,06 s y monolito 113,9 s. Ver `docs/RENDIMIENTO.md`.

La escalabilidad se mide con el número de Workers (líneas de `analitica.trabajadores` y procesos levantados) y con `AMI_WORKER_HILOS`. El log del Master indica cuántos Workers entregaron resultados y cuántas tareas se reasignaron.

### 7.3 Ingesta en tiempo real y simulador

El simulador es el mismo para ambos destinos; `--endpoint` apunta a `9000` (monolito) o `10100` (distribuida).

```bash
cd src/simulador-ami
java -jar build/libs/simulador-ami-*-all.jar --config config/simulacion.yaml \
  --endpoint "IRecepcionDatagramas:tcp -h <IP_ZT_Ux> -p 10100" --modo rafaga --tasa 1000 --duracion 60 \
  --forzar-last-gasp 20 --forzar-tamper 20
```

El simulador necesita los CSV de topología. En el portátil los toma de `data/raw/`; en una PC de la U hay que indicarlos con `--topologia ~/ami_miguel/salida/anual_16_transformadores` (`correr-experimento.sh` lo resuelve solo, o con la variable `SIM_TOPOLOGIA`).

Los resultados (latencia por llamada, success rate, missing rate, críticos confirmados de N) salen por consola y en `resultados/simulador-*.csv`. Los percentiles se calculan después con Python sobre el CSV de llamadas.

### 7.4 Protocolo experimental completo

```bash
cd ~/ami_miguel/app/arquitectura-distribuida
scripts/correr-experimento.sh distributed <IP_ZT_Ux> 3     # nominal, ráfagas 100/500/1000/5000, críticos; 3 repeticiones
scripts/correr-experimento.sh monolith    <IP_ZT_Uy> 3     # lo mismo contra el monolito
```

Deja en `~/ami_miguel/resultados/<destino>-<fecha>/`: un log y un resumen por escenario y repetición, y `entorno.txt` con `uptime`, núcleos y `ping`. Variables: `AMI_DURACION` (60 s por escenario) y `AMI_TASAS`. Reglas del experimento (D7 de `AGENTS.md`): mismas condiciones de hardware y red, una implementación a la vez, descartar corridas con carga ajena alta (`uptime` antes y después), medir el RTT de ZeroTier con `ping -c 100` antes de cada sesión, y si el simulador no puede correr en una PC de la misma red local, documentarlo como limitación.

### 7.5 Fallo inducido (comparación de fiabilidad)

Con una ráfaga de 500/s y 20 críticos corriendo, detener y volver a levantar el servidor unos segundos:

```bash
scripts/nodo.sh ingesta detener; sleep 4; scripts/nodo.sh ingesta iniciar     # distribuida
scripts/detener.sh; sleep 4; scripts/iniciar.sh                              # monolito (carpeta monolito-base)
```

En el portátil, con `kill -9` al nodo 2 en tres cargas, no se perdió ningún datagrama confirmado y llegaron todos los críticos (`docs/RENDIMIENTO.md`). Los normales enviados mientras el nodo está abajo no se confirman porque el simulador no los reintenta. El nodo 2 reencola al arrancar lo que estaba en el diario sin confirmar.

#### Críticos pendientes del emisor

El simulador guarda cada crítico en `datos/emisor/criticos-<destino>.log` (dentro de la carpeta `simulador-ami`) antes de enviarlo. Si el servidor está caído más de lo que duran los reintentos, o el simulador muere, se recuperan al volver a arrancarlo o con:

```bash
java -jar build/libs/simulador-ami-*-all.jar --config config/simulacion.yaml --target distributed \
  --endpoint "IRecepcionDatagramas:tcp -h <IP_ZT_Ux> -p 10100" --reenviar     # sale con código 1 si algo sigue pendiente
```

Demostración: con una ráfaga en curso, detener el servidor, matar el simulador, volver a levantar el servidor y ejecutar `--reenviar`. Antes de una tanda de experimentos, comprobar que no queden pendientes: se reenviarían al empezar (no cuentan en las métricas de la corrida, pero sí llegan a la base). `--sin-persistencia` la desactiva; usar la misma opción contra los dos sistemas.

### 7.6 Dashboard, terminal y tercero

```bash
# Desde la carpeta que contiene certificados/ (por ejemplo ~/ami_miguel); usar las rutas completas del jar y del YAML
# Dashboard del operador
java -jar arquitectura-distribuida-*-all.jar dashboard --config config/arquitectura.yaml \
  --usuario operador1 --clave operador1          # abre http://127.0.0.1:8081
# En el YAML o con AMI_CLIENTES_GATEWAY: IAPIGateway:ssl -h <IP_ZT_U3> -p 10443

# Terminal de campo: guarda y reenvía (si no hay conexión, queda en el diario local y se reintenta)
java -jar ...-all.jar terminal --config ... --medidor SM-0009 --evento TAMPER --obs "sello roto"
java -jar ...-all.jar terminal --config ... --reenviar

# Consumidor externo: indicadores por el gateway; --repetir 2 muestra la caché del proxy
java -jar ...-all.jar cliente --config ... --anio 2025 --mes 12 --repetir 2
```

Usuarios de ejemplo (YAML del nodo 3, `almacenamiento.usuarios`; el nodo 3 los copia a la tabla `usuario` de `ami_cod` al arrancar, guardando solo la huella de la clave; cambiarlos antes de la sustentación y reiniciar el nodo 3): `admin` (todo), `operador1` (todas las zonas), `operador2` (Comuna 2 y 22), `cuadrilla1` (reportes de campo), `tercero1` (solo indicadores). El dashboard recibe los cambios por callback (Observer): lanzar el simulador y ver cambiar los transformadores sin que la página consulte al servidor.

## 8. Orquestar una demostración en vivo

1. `scripts/iniciar-todo.sh` (o los pasos de la variante B) y comprobar los puertos.
2. Abrir el dashboard y el monolito (`http://<IP_ZT_Uy>:8080`) lado a lado.
3. Simulador contra cada uno con una ráfaga y eventos críticos forzados.
4. Detener el nodo 2 / el monolito unos segundos para mostrar la diferencia de fiabilidad.
5. Lanzar el balance en ambos y mostrar tiempo y validación 192/192.

Probar este guion completo desde cero en las PC de la U antes de la fecha.

## 9. Problemas frecuentes

| Síntoma | Causa y arreglo |
|---|---|
| `IceSSL: server did not supply a certificate` | El certificado del servidor no se encadena a `confianza.p12`: regenerar con `generar-certificados.sh` (CA propia) y copiar el mismo `confianza.p12` al cliente |
| `keystore password was incorrect` | `ssl.clave` distinta de la usada al generar |
| `ClassNotFoundException ... ThreadPool` o nodos que se cuelgan | Se reemplazó el jar con el nodo corriendo. Detener los nodos antes de volver a copiar el jar |
| El dashboard no recibe avisos | IceStorm no accesible desde el nodo 5, o `AMI_APLICACION_NOTIFICADOR_PUBLICADO` no es alcanzable desde IceStorm. Revisar `logs/aplicacion-*.log` (reintenta la suscripción cada 30 s) |
| `iniciar-todo.sh` dice que el nodo 4 no mostró `Nodo 4 listo` | Scripts anteriores al 2026-11-29: el Master imprime `Nodo 4 (Master) listo`. Actualizar `nodo.sh`; el nodo sí arrancó, pero el nodo 5 queda sin arrancar |
| `columnar` falla con `IDataReader no abrio 2025-N: The connection attempt failed` | El nodo 3 no pudo abrir la conexión JDBC (visto con la máquina con carga 15 por otro equipo). Agregar `?connectTimeout=60` a las URL de `entorno.sh`, reiniciar el nodo 3 y repetir con `AMI_WORKER_COLUMNAR_HILOS_CONSTRUCCION=2` |
| Un script responde `DETENIDO: la base esta en mantenimiento` | Hay un candado de `bd-mantenimiento.sh`. Ver quién y por qué con `bd-mantenimiento.sh estado`; no borrarlo a mano |
| `No responde ITimeSeriesStore tras 60 s` | El nodo 3 no está arriba o el host es otro: revisar `AMI_*_TIME_SERIES_STORE` |
| Todo llega como `Duplicado` al repetir una corrida | La clave es `(meter_id, ts)`. El simulador usa hora real creciente; si se reutiliza un replay con los mismos timestamps, vaciar `lectura_tiempo_real` |
| El balance tarda mucho más que lo medido | La tabla no está en caché del SO o hay carga ajena (`uptime`); la PC es compartida |
| Puerto ocupado | Cambiar el puerto en el YAML (o `AMI_<RUTA>`), siempre mayor que 1024 |
| El simulador no conecta por ZeroTier | `nc -vz`; si hay firewall, correr el simulador en la misma PC |

## 10. Limpieza al terminar

```bash
scripts/detener-todo.sh          # incluye los Workers
scripts/postgres-usuario.sh detener
# opcional: borrar solo lo propio, nunca el dataset ni el archivo "s"
rm -rf ~/ami_miguel/app ~/ami_miguel/run ~/ami_miguel/logs ~/ami_miguel/icestorm ~/ami_miguel/datos
```

`~/ami_miguel/` es la carpeta de trabajo del proyecto (no se borra entera: contiene herramientas y muestras reutilizables).

## 11. Registro del redespliegue del 2026-11-29 (sala 205, `205m05`)

Se volvió a desplegar el monolito y la distribuida con el código corregido de `feat/despliegue-experimentos` (Master/Worker, commit `ed003d2` y correcciones posteriores), todo en la `205m05` (variante A).

| Paso | Resultado |
|---|---|
| Verificación de la base (puerto 5440) | Sin sesiones ajenas, sin transacciones abiertas o preparadas, sin replicación y sin procesos del proyecto vivos. El cluster escucha solo en `localhost`: ningún otro computador puede conectarse. Contadores de escritura de `pg_stat_database` sin cambios entre la verificación y la limpieza |
| Bloqueo | `bd-mantenimiento.sh bloquear` a las 13:25 |
| Respaldo | `~/ami_miguel/respaldos/20261129/`: dumps de las tablas de resultados de `ami_monolito` (7,1 MB) y `ami_series` (27 MB), la app anterior, la cola durable, los críticos del emisor, el almacén columnar anterior y `entorno.sh` |
| Limpieza | `lectura_tiempo_real`, `alarma`, `corrida_balance`, `balance_mensual` y `balance_circuito` vaciadas en las dos bases; `estado_transformador` en `SIN_DATOS`. Histórico intacto: 151.372.800 filas, 16.819.200 de macromedidores, 144 identificadores |
| Monolito | Balance 2025: 151.372.800 filas, 192/192 correctas, 42 críticos, diferencia máxima 0,0018 %, **VALIDACION APROBADA** |
| Distribuida | Columnar reconstruido (151.372.800 filas). Balance con 2 Workers y 12 tareas, 0 reasignaciones: 192/192, 42 críticos, **VALIDACION APROBADA** |
| Jar final (14:27) | Se eliminó el código del Fork/Join que ya no se usaba (commit `a1e3c3d`) y se reemplazó el jar en la U tras verificar que todas las conexiones a la base eran de nuestros nodos. Corrida 3: 2 Workers, 12 tareas, 192/192, **VALIDACION APROBADA**. El jar anterior quedó en `respaldos/20261129/arquitectura-distribuida-con-forkjoin.jar` |
| Resultados | `resultados/balance-distribuida.csv` rehecho con la cabecera del formato nuevo y solo las corridas del 29; el original en `respaldos/20261129/balance-distribuida-formato-viejo.csv` |

No se reimportó el histórico (el esquema no cambió y los conteos cuadraban). No se ejecutó el simulador: `lectura_tiempo_real` y `alarma` quedaron vacías para los experimentos.

**Los tiempos de ese día no sirven para la comparación**: otro equipo tenía un PostgreSQL en Docker con un `ANALYZE` largo y la carga de la máquina estuvo entre 6 y 19 (8 núcleos), con el disco al 70 a 96 % de presión. Medir con la máquina tranquila (`uptime` menor que 1) y con una sola implementación arriba. Ver `docs/RENDIMIENTO.md`, sección 6.

### Validación experimental de esa tanda

El protocolo completo (sección 7.4) se corrió con la base recién limpiada. Resultados, tablas, gráficas y conclusiones en [`docs/experimentos/comparacion-20261129/README.md`](experimentos/comparacion-20261129/README.md). En resumen:

| Medida | Monolito | Distribuida (1 PC) |
|---|---|---|
| Throughput con 64 emisores | 99 dps | 643 dps |
| Latencia p95 con 64 emisores | 902 ms | 157 ms |
| Críticos confirmados (ráfaga de 500/s) | 312 de 312 | 320 de 320 |
| Fallo inducido de 10 s: missing rate | 0,43 | 0,40 |
| Balance anual de 151.372.800 lecturas | 187,8 ± 4,0 s | 0,9 ± 0,1 s (Master/Worker, almacén columnar) |

El monolito se midió el 29 (33 de 33 corridas limpias). Como la máquina estuvo saturada por otros equipos esa tarde, el tiempo real de la distribuida combina sus corridas limpias del 28 y del 29, con el mismo código de ingesta y el mismo simulador (justificación en la sección 2.1 del informe).
