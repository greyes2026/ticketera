# Ticketera Virtual — Etapa I: Core

## Descripción

Desarrollo del núcleo funcional de la Ticketera Virtual, que comprende backend, APIs, autenticación, gestión de eventos, compra de tickets y mockups de los principales flujos.

## Microservicios

| Microservicio | Responsabilidad |
|---|---|
| Identidad y acceso | Registro, autenticación, emisión de JWT y administración de permisos. |
| Gestión de eventos | Creación, edición, consulta, publicación y despublicación de eventos. |
| Inventario y compras | Inicialización de inventario, consulta de disponibilidad y procesamiento de compras. |
| Bitácora y auditoría | Registro, replicación y consulta administrativa de eventos de auditoría. |

## Organización del equipo

| Área | Tareas | Responsable |
|---|---|---|
| Identidad y acceso | 1.1 a 1.4 | Cristian |
| Gestión de eventos | 2.1 a 2.4 | Gustavo |
| Inventario y compras | 3.1 a 3.5 | Gustavo |
| Bitácora y auditoría | 4.1 a 4.4 | Cristian |
| Integración del sistema | 5.1 a 5.3 | Gustavo |

## Documentación del proyecto

Los artefactos y acuerdos técnicos se encuentran organizados en:

- `openspec/ADRs.md`: decisiones técnicas aprobadas.
- `openspec/changes/etapa-i-ticketera-core/proposal.md`: alcance y objetivos de la etapa.
- `openspec/changes/etapa-i-ticketera-core/design.md`: diseño técnico.
- `openspec/changes/etapa-i-ticketera-core/specs/`: especificaciones funcionales.
- `openspec/changes/etapa-i-ticketera-core/tasks.md`: tareas de implementación.
- `openspec/changes/etapa-i-ticketera-core/contratos-v2.md`: contratos de integración entre servicios.

## Flujo de trabajo

El desarrollo se organiza mediante OpenSpec, en tres etapas incrementales. Cada etapa se gestiona como un *change*, siguiendo el flujo:

**`proposal → specs → design → tasks → implement → archive`**

Las pautas de contribución, ramas, pruebas y CI se documentan en `CONTRIBUTE.md`.

### Flujo de ramas y decisiones

El equipo trabajará con ramas de funcionalidad alineadas a los microservicios o áreas asignadas. Queda a criterio de cada desarrollador trabajar en ramas individuales por microservicio o agrupar sus servicios en una rama de trabajo, integrando siempre los cambios hacia la rama compartida mediante Pull Requests.

Durante la implementación, la comunicación entre servicios se regirá por los contratos definidos en `contratos-v2.md`, mientras que las decisiones técnicas y los parches de diseño se regirán por `openspec/ADRs.md`. Cualquier modificación de estos contratos o decisiones requerirá revisión y acuerdo previo entre los desarrolladores antes de su integración.

## Entregables

- `CONTRIBUTE.md` con el flujo de trabajo del equipo.
- Changes de OpenSpec archivados con sus especificaciones, diseño y tareas.
- Mockups de los flujos principales.
- APIs funcionales.
- Pruebas de unidad e integración.
- Datos iniciales variados.
- Entorno reproducible para desarrollo y evaluación.
- Bitácora de documentación del proyecto.
