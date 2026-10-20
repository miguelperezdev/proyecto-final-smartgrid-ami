# Parcial 2 — Arquitectura Funcional Smart Grid AMI

Arquitectura funcional (parcial) del sistema de **operación y telemetría masiva de la red eléctrica inteligente (AMI)** del Centro de Operación y Distribución (COD) de Cali, desarrollada con el **método Dorfman**, **UML 2.5** y **escenarios de atributos de calidad (QAW)**.

## Información académica

| Campo | Detalle |
|---|---|
| Integrantes | Danna Isabel Zambrano Sánchez — A00404131<br>Miguel Perez — A00407054 |
| Universidad | Universidad Icesi — Facultad de Ingeniería, Diseño y Ciencias Aplicadas |
| Asignatura | Ingeniería de Software IV (09775 - TIC) · NRC 10865 |
| Periodo | 2026-2 |
| Profesor | Alejandro Peñaranda Agudelo |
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
| Dispositivos | 800.000 → 2.000.000 Smart Meters, miles de macromedidores y terminales de campo (y sensores de subestación según R11) |
| Volumen declarado | 15–25 millones de datagramas/día (≈ 174–289 datagramas/s en promedio) |
| Volumen teórico por periodicidad | 1.152 a 5.760 millones/día; techo de diseño ≈ 66.667 datagramas/s (2 M medidores cada 30 s) |
| Procesamiento | Flujo continuo (eventos y estado) + lotes (balance mensual del piloto) |

El volumen declarado es solo el 1,3 %–2,2 % del teórico: se usa como carga nominal y el teórico como techo del escalamiento horizontal (ver informe §6.2).

## Metodología

El informe tiene esta estructura:

1. **Introducción y contexto.**
2. **Clasificación y análisis de requerimientos:** proceso o producto, funcional o no funcional y origen de los RAS (Bass/SEI), con el formato del ejercicio de clasificación del curso.
3. **Método Dorfman:** fase 1 (agrupar, jerarquizar, ordenar) y fase 2 (particionar en sistema, subsistemas y componentes, asignar, sub-especificar).
4. **Entregable A:** CUC de R4 y R7 con los requerimientos directamente implicados y especificación bicolumnar de UC09 (R4) y UC15 (R7).
5. **Entregable B:** tarjetas CRC, diagrama de componentes e interfaces y matriz de trazabilidad.
6. **Entregable C:** despliegue UML 2.5 (mismos nodos y componentes que el diagrama de componentes, con artefactos y protocolos) y taxonomía de Flynn.
7. **Entregable D:** tres escenarios QAW con las seis partes canónicas.
8. **Verificación de consistencia** y 9. **Conclusiones.**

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

**Flujo de telemetría:** medidor / colector RF Mesh → clúster MQTT/CoAP → bus Kafka particionado por transformador → Flink (decodificar, clasificar, calcular estado) → Cassandra (series de tiempo) y Parquet en MinIO (histórico) → servicios del COD → consola web por WebSocket. El balance mensual (R7) corre en Spark sobre el histórico particionado por año/mes/circuito.

**Decisiones de distribución:** separar el flujo continuo del análisis por lotes; desacoplar ingesta y procesamiento con un bus particionado y replicado (RF = 3); escalar cada clúster añadiendo nodos; datos y seguridad como servicios compartidos. Las tecnologías son propuestas del diseño, no imposiciones del enunciado.

## Entregables

| Apartado del enunciado | Dónde está |
|---|---|
| Informe completo (Word) | [Informe_Parcial2_SmartGrid_AMI.docx](entrega/Informe_Parcial2_SmartGrid_AMI.docx) |
| Clasificación y RAS | Informe §2 |
| Dorfman fases 1 y 2 | Informe §3 · [Fishbone](entrega/Diagramas/Fishbone_Mision_COD.pdf) · [BDD](entrega/Diagramas/BDD_Particionamiento_3_Niveles.pdf) |
| **A. CUC y bicolumnar** | Informe §4 · [CUC de R4 y R7](entrega/Diagramas/CUC_Contextual_Smart_Grid_AMI.pdf) |
| **B. Tarjetas CRC** | Informe §5 · [Componentes](entrega/Diagramas/Componentes_Sistema_Smart_Grid_AMI.pdf) · PDF `CRC_*` |
| **C. Deployment UML 2.5** | Informe §6 · [Deployment](entrega/Diagramas/Deployment_UML25.pdf) |
| **D. Escenarios QAW** | Informe §7 · [QAW_Escenarios_SmartGrid_AMI.docx](entrega/QAW_Escenarios_SmartGrid_AMI.docx) (plantilla del curso) |

## Estructura del repositorio

```text
parcial2-smartgrid-ami/
├── README.md
├── enunciado/
│   └── Parcial_2_SmartGrid_AMI.pdf
└── entrega/
    ├── Informe_Parcial2_SmartGrid_AMI.docx      Informe con todos los diagramas y tablas
    ├── QAW_Escenarios_SmartGrid_AMI.docx        Tres escenarios QAW en la plantilla del curso
    ├── Diagramas/
    │   ├── SmartGrid_AMI.vpp                    Proyecto editable de Visual Paradigm (9 diagramas)
    │   └── *.pdf                                Un PDF vectorial por diagrama
    └── Matrices de trazabilidad/                Las tablas del informe en Excel (apoyo)
        ├── Clasificacion_Requerimientos_R1_R15.xlsx
        ├── Dorfman_Fase1_Agrupar_Jerarquizar_Ordenar.xlsx
        ├── Dorfman_Fase2_Particion_Asignacion_Subespecificacion.xlsx
        ├── Tarjetas_CRC.xlsx
        └── Matriz_Trazabilidad_R_UC_Componente.xlsx
```

## Diagramas

| PDF | Diagrama |
|---|---|
| Fishbone_Mision_COD | Fishbone de la misión del COD (Dorfman fase 1) |
| CUC_Contextual_Smart_Grid_AMI | Casos de uso contextual de R4 y R7 |
| BDD_Particionamiento_3_Niveles | BDD: partición en tres niveles |
| CRC_* | Tarjetas CRC por subsistema |
| Componentes_Sistema_Smart_Grid_AMI | Componentes e interfaces del sistema |
| Deployment_UML25 | Deployment UML 2.5 con artefactos y protocolos |

Los PDF son vectoriales y el informe ya trae cada diagrama insertado. Para editar un diagrama, abrir `SmartGrid_AMI.vpp` en Visual Paradigm (*File → Open Project*).

## Estado del trabajo

| Elemento | Estado |
|---|---|
| Clasificación R1–R15, RAS y orígenes | Elaborado |
| Dorfman fases 1 y 2, BDD de tres niveles, 22 tarjetas CRC | Elaborado |
| CUC de R4 y R7 y especificación bicolumnar | Elaborado |
| Deployment UML 2.5 y análisis de Flynn | Elaborado |
| Escenarios QAW E1–E3 | Elaborados; **las medidas son objetivos de diseño, no resultados medidos** |
| Balance de pérdidas con datos reales | **Pendiente:** los CSV del piloto no se han entregado |
| Validación de R15 con el cliente | **Pendiente** (R15 es requerimiento de proceso) |

## Autores

- **Danna Isabel Zambrano Sánchez** — A00404131 — Universidad Icesi.
- **Miguel Perez** — A00407054 — Universidad Icesi.
