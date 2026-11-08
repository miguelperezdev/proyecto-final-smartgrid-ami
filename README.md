# Proyecto Final — Arquitectura distribuida, patrones y simulación para Smart Grid AMI

Refinamiento arquitectónico del sistema de operación y telemetría AMI del Centro de Operación y Distribución (COD) de Cali. Parte de la arquitectura funcional del Parcial 2 (método Dorfman, 22 componentes), aplica la retroalimentación sobre el CUC y el Deployment, prioriza los drivers con escenarios QAW, integra los patrones de la Unidad 3 y compara una implementación monolítica de línea base con la arquitectura distribuida refinada.

## Información académica

| Campo | Detalle |
|---|---|
| Integrantes | Danna Isabel Zambrano Sánchez — A00404131<br>Miguel Perez — A00407054<br>Daniel Nastul — A00407233 |
| Universidad | Universidad Icesi — Facultad de Ingeniería, Diseño y Ciencias Aplicadas |
| Asignatura | Ingeniería de Software IV (09775 - TIC) · NRC 10865 · 2026-2 |
| Profesor | Alejandro Peñaranda Agudelo |

## Estructura del repositorio

```text
├── README.md
├── docs/
│   ├── Informe Arquitectura SmartGrid AMI.pdf    Documento maestro: base del Parcial 2, fases 1 a 3, Anexo IAG y diagramas
│   ├── Informe Arquitectura SmartGrid AMI.docx   Fuente editable del informe
│   ├── SmartGrid AMI Architecture.vpp            Proyecto de Visual Paradigm (CUC y Deployment UML 2.5)
│   └── parcial2-base/                            Material del Parcial 2 que sirve de base (no se entrega)
└── src/                                          Código (lo agrega el equipo de implementación)
    ├── monolito-base/
    ├── arquitectura-distribuida/
    └── simulador-ami/
```

## Contenido del informe

| Parte | Contenido |
|---|---|
| Base funcional del Parcial 2 | Matrices del Excel: clasificación R1–R15, Dorfman Fase 1 (agrupar, jerarquizar, ordenar), Dorfman Fase 2 (particionar, asignar, sub-especificar) y resumen CRC |
| Fase 1 | Retroalimentación aplicada al CUC y al Deployment, matriz de drivers, 6 escenarios QAW en la plantilla del curso y trade-offs |
| Fase 2 | Estilos y fichas de 7 patrones: Broker, Asynchronous Queuing, Reliable Messaging, Observer, MVC, Proxy y procesamiento distribuido |
| Fase 3 | CUC de todo el sistema y Deployment con «executionEnvironment», artefactos, componentes, bola-enchufe, protocolos y Flynn |
| Fase 4 | Pendiente: implementación, pruebas y resultados (se agrega cuando esté el código) |
| Anexo IAG | Declaración de uso de IA generativa con registro de prompts |

## Arquitectura refinada (resumen)

```text
Smart Meter / Macromedidor ─► Colector de borde ─► Nodo de ingesta ─► Broker (colas durables) ─► Procesamiento en tiempo real
     (emisor confiable)                                                      │                 (consumidores)
Terminal de campo ─────────────────────────────►┘                            ▼
                                                     Servidor de aplicaciones del COD ─► Estaciones del COD
                                                     (MVC + Observer por zona)           (WebSocket)
Cliente externo ─► Gateway de APIs (Proxy) ─►┘                │
                                                              ▼
                                         Maestro de analítica ─► Trabajadores (procesamiento distribuido) ─► Series de tiempo por mes
```

## Pendientes

| Elemento | Estado |
|---|---|
| Código de `src/monolito-base`, `src/arquitectura-distribuida` y `src/simulador-ami` | Lo implementa el equipo; el Deployment de la figura 2 es la referencia |
| Ejecución de las pruebas de la sección 5 y llenado de las tablas 25 y 27 a 32 | Pendiente |
| Umbral de pérdidas para clasificar transformadores y circuitos críticos | Lo fija el equipo con el dataset |
| Prompts de cada integrante en el Anexo IAG | Completar |

## Cómo reproducir los experimentos

Se completa cuando el código esté en `src/`: requisitos, cómo cargar el dataset anual, cómo levantar cada implementación, cómo correr el simulador y cómo generar las tablas y gráficas de la sección 5.
