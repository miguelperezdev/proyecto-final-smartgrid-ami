# Simulador AMI

Generador de carga que emula de forma concurrente medidores inteligentes, macromedidores de transformador y terminales portátiles de campo. Emite datagramas con el contrato R12 y dispara los eventos críticos del proyecto.

## Dispositivos

| Dispositivo | Eventos que puede emitir |
|---|---|
| Medidor inteligente | NORMAL, VOLTAGE_DIP, OVERLOAD, LAST_GASP, TAMPER |
| Macromedidor de transformador | NORMAL, OVERLOAD |
| Terminal de campo | NORMAL, TAMPER |

## Independencia de la implementación

El simulador solo se comunica por red. El parámetro `--target` cambia el destino, no el tráfico generado.

```bash
./gradlew run --args="--config config/simulacion.yaml --target monolith"
./gradlew run --args="--config config/simulacion.yaml --target distributed"
```

## Configuración

El archivo `config/simulacion.yaml` define:

- Cantidad de medidores, macromedidores y terminales.
- Intervalo de envío y ráfaga opcional.
- Probabilidad de cada evento.
- Semilla para que las corridas sean reproducibles.
- Duración de la prueba y archivo de métricas.

## Estructura

```text
simulador-ami/
├── build.gradle
├── config/simulacion.yaml
└── src/main/java/co/edu/icesi/ami/simulador/
    ├── dispositivos/    Medidor, macromedidor y terminal
    ├── trafico/         Ritmo, ráfagas y semilla
    ├── eventos/         Generación de eventos críticos
    └── metricas/        Registro de envíos, ACK y latencias
```

## Ejecución

```bash
./gradlew run --args="--config config/simulacion.yaml --target monolith"
```

Durante la ejecución se imprime un resumen periódico con datagramas enviados, confirmados, pendientes y latencias.
