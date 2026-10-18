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

El volumen declarado es solo el 1,3 %–2,2 % del teórico: se usa como carga nominal y el teórico como techo del escalamiento horizontal (ver informe §8.2).

## Metodología

El informe sigue el orden del enunciado:

1. **Requerimientos elicitados** R1–R15 (texto literal).
2. **Clasificación formal y RAS:** proceso o producto, funcional o no funcional y origen de los RAS (Bass/SEI), con el formato del ejercicio de clasificación del curso.
3. **Dorfman Fase 1:** agrupar (stakeholders y concerns, Fishbone, áreas funcionales), jerarquizar y ordenar los flujos de R4 y R7.
4. **Entregable A:** diagrama de casos de uso contextual (CUC) de todo el sistema (un límite por área funcional, con R4 y R7 completos) y especificación bicolumnar Actor | Sistema.
5. **Dorfman Fase 2 y entregable B:** particionar (sistema, subsistemas, componentes), asignar y sub-especificar con tarjetas CRC; un solo diagrama de componentes de todo el sistema (nodos, entornos, subsistemas, componentes e interfaces).
6. **Entregable C:** diagrama de despliegue UML 2.5 con los mismos nodos, componentes e interfaces del diagrama de componentes, más artefactos y protocolos; taxonomía de Flynn.
7. **Entregable D:** tres escenarios QAW en el formato del curso.
8. **R15:** diagramas de estados de la alarma y de la sesión del operador.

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
| Requerimientos y clasificación / RAS | Informe §3–4 · [Clasificacion_Requerimientos_R1_R15.xlsx](entrega/Matrices%20de%20trazabilidad/Clasificacion_Requerimientos_R1_R15.xlsx) |
| Dorfman Fase 1 | Informe §5 · [Dorfman_Fase1](entrega/Matrices%20de%20trazabilidad/Dorfman_Fase1_Agrupar_Jerarquizar_Ordenar.xlsx) · [Fishbone](entrega/Diagramas/Fishbone_Mision_COD.pdf) |
| **A. CUC y bicolumnar** | Informe §6 · [CUC contextual del sistema](entrega/Diagramas/CUC_Contextual_Smart_Grid_AMI.pdf) |
| **B. Dorfman Fase 2 y tarjetas CRC** | Informe §7 · [BDD](entrega/Diagramas/BDD_Particionamiento_3_Niveles.pdf) · [Dorfman_Fase2](entrega/Matrices%20de%20trazabilidad/Dorfman_Fase2_Particion_Asignacion_Subespecificacion.xlsx) · [Tarjetas_CRC.xlsx](entrega/Matrices%20de%20trazabilidad/Tarjetas_CRC.xlsx) |
| **C. Deployment UML 2.5** | Informe §8 · [Deployment](entrega/Diagramas/Deployment_UML25.pdf) · [Componentes](entrega/Diagramas/Componentes_Sistema_Smart_Grid_AMI.pdf) |
| **D. Escenarios QAW** | Informe §9 · [QAW_Escenarios_SmartGrid_AMI.docx](entrega/QAW_Escenarios_SmartGrid_AMI.docx) (plantilla del curso) |
| R15 — Estados | Informe §10 · [Alarma](entrega/Diagramas/Estados_Alarma_Electrica_R15.pdf) · [Sesión](entrega/Diagramas/Estados_Sesion_Operador_R15.pdf) |
| Trazabilidad R – UC – Componente | [Matriz_Trazabilidad_R_UC_Componente.xlsx](entrega/Matrices%20de%20trazabilidad/Matriz_Trazabilidad_R_UC_Componente.xlsx) |
| Verificación contra la rúbrica | [Verificacion_Rubrica.xlsx](entrega/Matrices%20de%20trazabilidad/Verificacion_Rubrica.xlsx) |

## Estructura del repositorio

```text
parcial2-smartgrid-ami/
├── README.md
├── enunciado/
│   └── Parcial_2_SmartGrid_AMI.pdf
└── entrega/
    ├── Informe_Parcial2_SmartGrid_AMI.docx      Informe en el orden del enunciado
    ├── QAW_Escenarios_SmartGrid_AMI.docx        Tres escenarios QAW en la plantilla del curso
    ├── Diagramas/
    │   ├── SmartGrid_AMI.vpp                    Proyecto editable de Visual Paradigm (12 diagramas)
    │   └── *.pdf                                Un PDF vectorial por diagrama
    └── Matrices de trazabilidad/
        ├── Clasificacion_Requerimientos_R1_R15.xlsx
        ├── Dorfman_Fase1_Agrupar_Jerarquizar_Ordenar.xlsx
        ├── Dorfman_Fase2_Particion_Asignacion_Subespecificacion.xlsx
        ├── Tarjetas_CRC.xlsx
        ├── Matriz_Trazabilidad_R_UC_Componente.xlsx
        └── Verificacion_Rubrica.xlsx
```

## Diagramas

| PDF | Diagrama |
|---|---|
| Fishbone_Mision_COD | Fishbone de la misión del COD (Dorfman Fase 1) |
| CUC_Contextual_Smart_Grid_AMI | Casos de uso contextual (CUC) de todo el sistema, con R4 y R7 |
| BDD_Particionamiento_3_Niveles | BDD: partición en tres niveles |
| CRC_* | Tarjetas CRC por subsistema |
| Componentes_Sistema_Smart_Grid_AMI | Diagrama de componentes de todo el sistema (nodos, subsistemas, componentes e interfaces) |
| Contratos_de_Interfaz | Operaciones de cada interfaz |
| Deployment_UML25 | Deployment UML 2.5 (misma estructura que el de componentes, con artefactos y protocolos) |
| Estados_* | Diagramas de estados (R15) |

Los PDF son vectoriales: se pueden ampliar o insertar en el informe sin que se vean borrosos. El informe deja un recuadro por diagrama con el nombre del PDF que va ahí. Para editar un diagrama, abrir `SmartGrid_AMI.vpp` en Visual Paradigm (*File → Open Project*).

## Estado del trabajo

| Elemento | Estado |
|---|---|
| Clasificación R1–R15, RAS y orígenes | Elaborado |
| Dorfman Fases 1 y 2, BDD de tres niveles, 22 tarjetas CRC | Elaborado |
| CUC del sistema (R4 y R7 completos) y especificaciones bicolumnares | Elaborado |
| Deployment UML 2.5 y análisis de Flynn | Elaborado |
| Escenarios QAW E1–E3 | Elaborados en el formato del curso; **las medidas son objetivos de diseño, no resultados medidos** |
| Diagramas de estados R15 | Elaborados; **validación formal con el cliente pendiente** |
| Diagramas dentro del informe | **Pendiente:** insertar cada PDF de `Diagramas/` en su recuadro |
| Balance de pérdidas con datos reales | **Pendiente:** los CSV del piloto no se han entregado (se definió el contrato de entrada) |

## Autores

- **Danna Isabel Zambrano Sánchez** — A00404131 — Universidad Icesi.
- **Miguel Perez** — A00407054 — Universidad Icesi.
