# Resultados del monolito en la U (2026-11-27)

Corrida completa del protocolo experimental (`src/simulador-ami/scripts/correr-experimento.sh --target monolith`) en `swarch@205m05`, de 12:41:58 a 13:14:20, con 3 repeticiones por escenario. Ninguna corrida quedó marcada `carga_alta` ni con error.

| Archivo | Contenido |
|---|---|
| `condiciones.txt` | Host, núcleos, memoria, endpoint y parámetros de la corrida |
| `corridas.csv` | Bitácora del script: una fila por corrida con inicio, fin, carga antes y después, y estado |
| `corridas-detalle.csv` | Métricas de cada corrida, para rastrear cada cifra de los resúmenes |
| `resumen-ingesta.md/.csv` | Media ± desviación por escenario |
| `resumen-balance.md/.csv` | Balance anual de la muestra de 16 transformadores |
| `*.png` | Throughput y latencia frente a la tasa pedida, balance anual y fallo inducido |

Se regeneran con:

```bash
python src/simulador-ami/scripts/analizar_experimentos.py <carpeta-de-la-corrida> --salida docs/experimentos/monolito-20261127
```

Los datos crudos (CSV por llamada del simulador y `vmstat`, unos 4 MB) no se versionan; siguen en `~/ami_miguel/experimentos/20261127-124158-monolith` en la U.

## Lectura de los resultados

| Hallazgo | Evidencia | Explicación |
|---|---|---|
| Techo de unos 105 datagramas/s | El throughput real es 97 a 106/s se pidan 100 o 5.000/s (`throughput-vs-tasa.png`) | Ingesta síncrona con un hilo de Ice: el ACK espera el `COMMIT` en PostgreSQL |
| p50 de 66,7 ms y p95 de 116,7 ms con desviación cero | `resumen-ingesta.md` | El disco es mecánico de 7.200 rpm: una vuelta dura 8,33 ms y cada `COMMIT` espera una. Con 8 hilos del simulador en cola, 8 × 8,33 = 66,7 ms; el p95 son 14 vueltas |
| El success rate sigue en 1,0 en las ráfagas | `resumen-ingesta.md` | El simulador espera el ACK antes de enviar más; la saturación se ve en el throughput y la latencia |
| Un corte de 10 s pierde 9 de 68 críticos (13 %) y el 42 % de los normales | Escenario `fallo` | Los reintentos del emisor (5, con espera de hasta 5 s) no alcanzan a cubrir el corte; el monolito no tiene cola que absorba la caída |
| Balance anual en 177,1 ± 2,0 s (854.680 filas/s) | `resumen-balance.md` | Recorrido secuencial en un hilo: 14,6 % de CPU de 8 núcleos, poco más de uno |

La zona gris de `fallo-inducido.png` va desde la orden de detener hasta que el script confirmó el arranque (puerto abierto); el servidor ya respondía uno o dos segundos antes.
