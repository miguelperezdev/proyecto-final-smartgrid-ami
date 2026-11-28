# Orquestación de las mediciones en la U

Scripts con los que se corrieron las mediciones de la Sección 5 en la sala 205, sin depender del portátil. Tienen
las direcciones de la sala escritas a mano (`192.168.7.6x`) y suponen el despliegue en `~/ami_miguel`, así que
son registro de lo que se ejecutó, no herramientas genéricas. El protocolo en sí está en `../correr-experimento.sh`.

Se lanzan con `setsid nohup <script> > /dev/null 2>&1 < /dev/null &` y guardan su log en `~/ami_miguel/logs/`.

| Script | Dónde corre | Qué hace |
|---|---|---|
| `orquestar.sh` | 205m05 | Primera tanda (2026-11-27): espera calma, completa el monolito y corre la distribuida en 1 PC |
| `orquestar-b.sh` | 205m04 | Primera tanda: cuando termina `orquestar.sh`, levanta la distribuida en 4 PC y corre el protocolo con el simulador en 205m04 |
| `orquestar2.sh` | 205m05 | Segunda tanda (2026-11-28): fallo y balance del monolito y la distribuida en 1 PC completa (`distribuida-1pc`) |
| `orquestar-b2.sh` | 205m04 | Segunda tanda de la variante de 4 PC. Con `AMI_B_SIN_ESPERA=1` y `AMI_B_ESCENARIOS` lo llama el supervisor |
| `supervisar.sh` | 205m04 | Vigila `orquestar2.sh`, repite con `correr-a.sh` lo que no tenga 3 repeticiones limpias (`../faltantes-experimento.sh`) y luego completa la variante de 4 PC. Con `AMI_SUP_SIN_FASE1=1`, `AMI_SUP_ESPERAR_LOG` y `AMI_SUP_LOG` se lanzó una segunda pasada que empieza cuando termina la primera (para repetir los fallos con el corte fuera de la corrida) |
| `correr-a.sh` | 205m05 | Tanda de reparación de una variante (`monolith` o `distribuida-1pc`) pedida por el supervisor |

Distribución de la variante de 4 PC: PostgreSQL y nodos 3 y 4 en 205m05 (los datos no se mueven), IceStorm y
nodo 2 en 205m02, nodo 5 en 205m03 y simulador en 205m04.

Por qué existe la segunda tanda: en la primera, el monolito no volvió a arrancar tras el fallo inducido (trampa
del puerto 9000 en `AGENTS.md`) y muchas corridas quedaron con carga ajena porque la espera de calma era de
10 minutos. La segunda espera hasta 3 h por corrida (`AMI_EXP_ESPERA_MAX_S`).
