# audit-logging Specification

## Purpose

Define la bitácora central de solicitudes HTTP, su replicación asíncrona y la consulta administrativa de solo lectura.

## Requirements

### Requirement: Registro de inicio y cierre HTTP
Cada servicio SHALL generar un `correlationId` único y registrar un evento `INICIADA` antes de autenticar y un evento `CIERRE` al completar cada solicitud HTTP.

#### Scenario: Solicitud pública
- **WHEN** una solicitud HTTP pública comienza y termina
- **THEN** genera y registra ambos eventos con el mismo `correlationId`

#### Scenario: Solicitud interna
- **WHEN** una solicitud llega a una ruta interna
- **THEN** valida la credencial de servicio y registra el padre solo si la credencial fue válida

### Requirement: Replicación asíncrona con deduplicación
La bitácora SHALL persistir y deduplicar eventos por `correlationId` y `eventType`, asociando inicio y cierre aunque lleguen fuera de orden.

#### Scenario: Persistencia central
- **WHEN** Bitácora recibe por primera vez un evento
- **THEN** lo persiste y publica el ACK correspondiente al servicio emisor

#### Scenario: Evento duplicado
- **WHEN** Bitácora recibe un evento ya persistido
- **THEN** vuelve a publicar el mismo ACK sin crear otro evento lógico

### Requirement: Consulta administrativa de auditoría
Un Administrador SHALL consultar eventos independientes con filtros, paginación y orden descendente por fecha.

#### Scenario: Consulta válida
- **WHEN** un Administrador autenticado envía parámetros válidos
- **THEN** devuelve `200` con eventos independientes y metadatos de la página y del conjunto completo

#### Scenario: Consulta no autorizada
- **WHEN** falta JWT válido o el usuario no posee `ADMINISTRADOR`
- **THEN** responde `401` o `403` según corresponda

#### Scenario: Fallo de persistencia local y fallback en inicio
- **WHEN** falla la persistencia local del outbox al registrar `INICIADA`
- **THEN** intenta la publicación directa a RabbitMQ con publisher confirm; si este fallback directo también falla, responde `503` sin ejecutar la autenticación ni la lógica de negocio

#### Scenario: Fallo de persistencia local y fallback en cierre
- **WHEN** falla la persistencia local del outbox al registrar `CIERRE`
- **THEN** intenta la publicación directa a RabbitMQ; si este fallback directo también falla, informa el error operativo conservando la respuesta funcional
