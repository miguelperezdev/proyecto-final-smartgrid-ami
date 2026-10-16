# Parcial 2 — Arquitectura Funcional Smart Grid AMI

Arquitectura funcional (parcial) del sistema de **operación y telemetría masiva de la red eléctrica inteligente (AMI)** del Centro de Operación y Distribución (COD) de Cali, desarrollada con el **método Dorfman**, **UML 2.5** y **escenarios de atributos de calidad (QAW)**.

## Información académica

| Campo | Detalle |
|---|---|
| Integrantes | Danna Isabel Zambrano Sánchez — A00404131<br>Miguel Perez — A00407054 |
| Universidad | Universidad Icesi — Facultad de Ingeniería, Diseño y Ciencias Aplicadas |
| Asignatura | Ingeniería de Software IV (09775 - TIC) · NRC 10865 |
| Periodo | 2026-2 |
| Profesores | Alejandro Muñoz Bravo · Alejandro Peñaranda Agudelo |
| Enunciado | [`enunciado/Parcial_2_SmartGrid_AMI.pdf`](enunciado/Parcial_2_SmartGrid_AMI.pdf) |

## Descripción

El COD supervisa cerca de **800.000 medidores inteligentes** (proyección a **2.000.000**), **~120 circuitos** de media tensión y miles de transformadores con macromedidor. Cada medidor envía un datagrama AMI cada 30 o 60 s por **NB-IoT, 4G o RF Mesh**, y al COD llegan **15–25 millones de datagramas diarios**. El sistema debe detectar en tiempo real eventos críticos (Last Gasp, caídas de tensión, sobrecargas, fraude) y, en un piloto con un año de datos de un sector, estimar cada mes el **balance de energía y las pérdidas no técnicas** por transformador y circuito.

## Objetivos

- **R4 — Visualización en tiempo real:** mostrar sobre el mapa georreferenciado de Cali el estado (normal, advertencia de sobrecarga, corte de energía, sospecha de fraude) de transformadores y circuitos.
- **R7 — Pérdidas no técnicas:** estimar por mes el balance entre la energía inyectada por el macromedidor y la suma de consumos de los medidores asociados.
- Clasificar los 15 requerimientos, aplicar Dorfman (Fases 1 y 2), diseñar el despliegue distribuido y formular tres escenarios QAW.

## Contexto técnico

| Aspecto | Valor |
|---|---|
| Jerarquía eléctrica | Subestación → circuito MT (13,2 kV) → transformador + macromedidor → medidores |
| Dispositivos | 800.000 → 2.000.000 medidores, miles de macromedidores, sensores de subestación, terminales de campo |
| Volumen declarado | 15–25 millones de datagramas/día (≈ 174–289 datagramas/s en promedio) |
| Volumen teórico por periodicidad | 1.152 a 5.760 millones/día; techo de diseño ≈ 66.667 datagramas/s (2 M medidores cada 30 s) |
| Procesamiento | Flujo continuo (eventos y estado) + lotes (balance mensual del piloto) |

El volumen declarado es solo el 1,3 %–2,2 % del teórico: se usa como carga nominal y el teórico como techo del escalamiento horizontal (ver informe §11.1).

## Metodología

1. **Clasificación de requerimientos:** proceso o producto, funcional o no funcional y origen de los RAS (Bass/SEI), con el formato del ejercicio de clasificación del curso.
2. **Dorfman Fase 1:** agrupar en áreas funcionales, jerarquizar (macro, obligatorios, condicionales) y ordenar los flujos de R4 y R7 (con Fishbone de la misión).
3. **Especificación:** diagrama de casos de uso contextual (CUC) y especificaciones bicolumnares Actor | Sistema.
4. **Dorfman Fase 2:** particionar (sistema → subsistemas → componentes), asignar requerimientos y sub-especificar con tarjetas CRC.
5. **Derivación arquitectónica:** componentes e interfaces UML 2.5, despliegue distribuido y análisis de Flynn.
6. **QAW:** tres escenarios en el formato QAW del curso (escenario, meta de negocio, elementos y preguntas), cuyos elementos contienen las seis partes canónicas y ponen a prueba las decisiones de arquitectura.

## Arquitectura propuesta

**Sistema `SmartGridAMI` → 8 subsistemas → 22 componentes.**

| Subsistema | Responsabilidad | Componentes |
|---|---|---|
| SubsistemaCampoBorde | Agente del colector RF Mesh y app de la terminal de campo | AgenteBordeAMI, InterfazBotoneraTerminal, GestorReporteCampo |
| SubsistemaIngestaTelemetria | Recibir, decodificar (R12) y publicar en un bus particionado | ReceptorDatagramasAMI, DecodificadorDatagramas, BusEventosAMI |
| SubsistemaProcesamientoTiempoReal | Clasificar eventos y mantener el estado de la red | ClasificadorEventosRed, CalculadorEstadoRed |
| SubsistemaSupervisionOperativa | Mapa de Cali, tiempo real por zona, alarmas | ConsolaWebCOD, ServicioMapaGeorreferenciado, PublicadorTiempoReal, GestorZonasOperador, GestorCicloAlarmas |
| SubsistemaAnaliticaEnergetica | Carga del piloto y balance mensual por lotes | ImportadorDatosPiloto, CalculadorBalanceEnergetico, ServicioAnaliticaPerdidas |
| SubsistemaDatosDistribuidos | Topología, series de tiempo e histórico particionado | GestorTopologiaRed, RepositorioSeriesTiempo, AlmacenHistoricoParticionado |
| SubsistemaSeguridadAcceso | Usuarios, roles, permisos y sesiones | GestorUsuariosRoles, GestorSesionesAutenticacion |
| SubsistemaInteroperabilidad | APIs para ciudadanos, empresas y reguladores | APIServiciosExternos |

**Flujo de telemetría:** medidor / colector RF Mesh → balanceador → clúster MQTT/CoAP → bus Kafka particionado por transformador → Flink (decodificar, clasificar, calcular estado) → Cassandra (series de tiempo) y Parquet en MinIO (histórico) → servicios del COD → consola web por WebSocket. El balance mensual (R7) corre en Spark sobre el histórico particionado por año/mes/circuito.

**Decisiones de distribución:** separar el flujo continuo del análisis por lotes; desacoplar ingesta y procesamiento con un bus particionado y replicado (RF = 3); escalar cada clúster añadiendo nodos; datos y seguridad como servicios compartidos. Las tecnologías son propuestas del diseño, no imposiciones del enunciado.

![Despliegue](entrega/06_Arquitectura/Deployment/14_Deployment_Arquitectura_Distribuida.png)

## Entregables

| Apartado del enunciado | Contenido | Archivos |
|---|---|---|
| Parte I — Clasificación y RAS | Matriz R1–R15 (Proceso, Producto, Func, No Func, RAS: Origen), justificación RAS, resumen, análisis de volumen | [Matriz_Requerimientos_R1_R15.xlsx](entrega/02_Clasificacion_RAS/Matriz_Requerimientos_R1_R15.xlsx) |
| Dorfman Fase 1 | Agrupar, jerarquizar, ordenar y Fishbone | [Dorfman_Fase1](entrega/03_Dorfman/Fase_1/Dorfman_Fase1_Agrupar_Jerarquizar_Ordenar.xlsx) · [Fishbone](entrega/03_Dorfman/Fase_1/01_Fishbone_Mision_COD.png) |
| **A. CUC contextual** | CUC general y vistas R4 y R7 | [General](entrega/04_Casos_Uso/Diagramas/02_CUC_General_SmartGrid.png) · [Vista R4](entrega/04_Casos_Uso/Diagramas/03_CUC_Vista_R4_Tiempo_Real.png) · [Vista R7](entrega/04_Casos_Uso/Diagramas/04_CUC_Vista_R7_Balance_Perdidas.png) |
| A. Bicolumnar | UC09 (R4), UC15 (R7), UC01, UC04 | [Especificaciones_Bicolumnares.pdf](entrega/04_Casos_Uso/Especificaciones_Bicolumnares/Especificaciones_Bicolumnares.pdf) · [.docx](entrega/04_Casos_Uso/Especificaciones_Bicolumnares/Especificaciones_Bicolumnares.docx) · [Catálogo](entrega/04_Casos_Uso/Especificaciones_Bicolumnares/Catalogo_CUC_y_Bicolumnares.xlsx) |
| **B. Dorfman Fase 2 y CRC** | Partición, asignación, sub-especificación, BDD y 22 tarjetas CRC | [Dorfman_Fase2](entrega/03_Dorfman/Fase_2/Dorfman_Fase2_Particion_Asignacion_Subespecificacion.xlsx) · [BDD](entrega/06_Arquitectura/BDD/05_BDD_Particionamiento_3_Niveles.png) · [Tarjetas CRC](entrega/05_CRC/Tarjetas_CRC/Tarjetas_CRC_SmartGrid.xlsx) |
| B. Vista complementaria | Componentes e interfaces (evidencia de consistencia) | [Ingesta](entrega/06_Arquitectura/Componentes/10_Componentes_Ingesta_Procesamiento.png) · [Supervisión](entrega/06_Arquitectura/Componentes/11_Componentes_Supervision_Operativa.png) · [Analítica](entrega/06_Arquitectura/Componentes/12_Componentes_Analitica_Seguridad_Interop.png) · [Contratos](entrega/06_Arquitectura/Interfaces/Contratos_Interfaz.xlsx) |
| **C. Deployment UML 2.5** | Nodos, entornos, artefactos, protocolos, Flynn | [Diagrama PNG](entrega/06_Arquitectura/Deployment/14_Deployment_Arquitectura_Distribuida.png) · [SVG](entrega/06_Arquitectura/Deployment/14_Deployment_Arquitectura_Distribuida.svg) · [Nodos_Protocolos_Flynn.xlsx](entrega/06_Arquitectura/Deployment/Nodos_Protocolos_Flynn.xlsx) |
| **D. Escenarios QAW** | E1 corte de un circuito (rendimiento), E2 crecimiento a 2.000.000 de medidores (escalabilidad), E3 falla de nodo durante una tormenta (disponibilidad), en el formato QAW del curso | [Formato Icesi PDF](entrega/07_QAW/Escenarios_QAW_Formato_Icesi.pdf) · [Word](entrega/07_QAW/Escenarios_QAW_Formato_Icesi.docx) · [Escenarios_Calidad.xlsx](entrega/07_QAW/Escenarios_Calidad.xlsx) |
| R15 — Estados | Alarma eléctrica y sesión de operador | [Alarma](entrega/09_Estados_R15/15_Estados_Alarma_Electrica.png) · [Sesión](entrega/09_Estados_R15/16_Estados_Sesion_Operador.png) · [Transiciones](entrega/09_Estados_R15/Estados_R15_Transiciones.xlsx) |
| Informe | Documento académico completo | [PDF](entrega/01_Informe/Informe_Parcial2_SmartGrid_AMI.pdf) · [Word](entrega/01_Informe/Informe_Parcial2_SmartGrid_AMI.docx) |
| Verificación | Matriz contra la rúbrica | [Matriz_Verificacion_Rubrica.xlsx](entrega/Matriz_Verificacion_Rubrica.xlsx) |

## Estructura del repositorio

```text
parcial2-smartgrid-ami/
├── README.md
├── enunciado/
│   └── Parcial_2_SmartGrid_AMI.pdf
├── entrega/
│   ├── Matriz_Verificacion_Rubrica.xlsx
│   ├── 01_Informe/                      Informe Word y PDF
│   ├── 02_Clasificacion_RAS/            Matriz R1–R15
│   ├── 03_Dorfman/
│   │   ├── Fase_1/                      Agrupar, jerarquizar, ordenar + Fishbone
│   │   ├── Fase_2/                      Partición, asignación, sub-especificación
│   │   └── Trazabilidad/                R → UC → componente → interfaz → nodo → QAW
│   ├── 04_Casos_Uso/
│   │   ├── Diagramas/                   CUC general, vista R4, vista R7
│   │   └── Especificaciones_Bicolumnares/
│   ├── 05_CRC/Tarjetas_CRC/             4 diagramas CRC + Excel
│   ├── 06_Arquitectura/
│   │   ├── BDD/  Componentes/  Interfaces/  Deployment/
│   ├── 07_QAW/                          Escenarios en formato QAW Icesi (Word/PDF) + Excel
│   ├── 08_Proyecto_UML/Fuentes_Editables/   SmartGrid_AMI.vpp + XML importable
│   └── 09_Estados_R15/                  Diagramas de estados y transiciones
```

## Cómo consultar la entrega

1. Abrir primero el **informe**: [`entrega/01_Informe/Informe_Parcial2_SmartGrid_AMI.pdf`](entrega/01_Informe/Informe_Parcial2_SmartGrid_AMI.pdf).
2. Los **diagramas** están en PNG (para ver) y SVG (vectorial, para ampliar sin pérdida) en las carpetas 03, 04, 05, 06 y 09 de `entrega/`.
3. Las **fuentes editables** están en [`entrega/08_Proyecto_UML/Fuentes_Editables/`](entrega/08_Proyecto_UML/Fuentes_Editables/):
   - `SmartGrid_AMI.vpp`: proyecto de **Visual Paradigm 18** con los 16 diagramas (abrir con *File → Open Project*).
   - `SmartGrid_AMI_VP.xml`: el mismo modelo en el formato XML de Visual Paradigm (importable con la herramienta de línea de comandos de VP `scripts/ImportXML.bat`, que crea un `.vpp` nuevo).
4. Las **matrices** (clasificación, Dorfman, trazabilidad, CRC, interfaces, QAW) están en los `.xlsx` de cada carpeta.

## Trazabilidad

- **Clasificación de requerimientos:** [`Matriz_Requerimientos_R1_R15.xlsx`](entrega/02_Clasificacion_RAS/Matriz_Requerimientos_R1_R15.xlsx) (hojas *Clasificación R1-R15*, *Justificación RAS*, *Resumen* con fórmulas, *Análisis de volumen*).
- **Asignación a componentes:** hoja *2. Asignar RF* de [`Dorfman_Fase2`](entrega/03_Dorfman/Fase_2/Dorfman_Fase2_Particion_Asignacion_Subespecificacion.xlsx): cada sub-requerimiento tiene un único componente responsable.
- **Correspondencias de extremo a extremo:** [`Matriz_Trazabilidad_R_UC_Componente_Nodo.xlsx`](entrega/03_Dorfman/Trazabilidad/Matriz_Trazabilidad_R_UC_Componente_Nodo.xlsx) — requerimiento → caso de uso → componente → interfaces → nodo → escenario QAW; cobertura requerimiento × componente; consistencia BDD ↔ CRC ↔ componente ↔ nodo.
- **Consistencia del modelo:** se verificó que cada interfaz tenga proveedor, que cada colaborador CRC esté conectado por una interfaz y que todo requerimiento funcional esté asignado (hoja *BDD ↔ CRC ↔ Componente ↔ Nodo*).

## Tecnologías de modelado utilizadas

- **Visual Paradigm 18.0** (licencia académica): proyecto `.vpp`, importación XML y exportación de diagramas por línea de comandos.
- **UML 2.5** (casos de uso, componentes, clases para contratos, despliegue, máquinas de estados) y **SysML 1.6** para el BDD.
- **Python** (openpyxl, python-docx, Pillow, PyMuPDF) para generar el XML de VP, las matrices y el informe desde un modelo de datos único.
- **Microsoft Word y Excel** para recalcular fórmulas, actualizar la tabla de contenido y exportar el PDF.

## Estado del trabajo

| Elemento | Estado |
|---|---|
| Clasificación R1–R15, RAS y orígenes | Elaborado y revisado |
| Dorfman Fases 1 y 2, BDD de tres niveles, 22 tarjetas CRC | Elaborado; consistencia del modelo verificada |
| CUC (general, R4, R7) y 4 especificaciones bicolumnares | Elaborado |
| Componentes, contratos de interfaz y despliegue distribuido | Elaborado; diagramas revisados visualmente |
| Escenarios QAW E1–E3 | Elaborados en el formato QAW del curso; **las medidas son objetivos de diseño, no resultados medidos** |
| Diagramas de estados R15 | Elaborados; **validación formal con el cliente pendiente** |
| Balance de pérdidas con datos reales | **Pendiente:** los CSV del piloto no están en el repositorio (se definió el contrato de entrada) |
| Declaración de uso de IA (Anexo A del informe) | **Pendiente:** los integrantes deben completar su revisión crítica |

## Autores

- **Danna Isabel Zambrano Sánchez** — A00404131 — Universidad Icesi.
- **Miguel Perez** — A00407054 — Universidad Icesi.
