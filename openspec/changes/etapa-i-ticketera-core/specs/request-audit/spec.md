# Spec Delta

## Purpose

Define la auditoría durable y consultable de solicitudes HTTP, incluyendo resultado, duración y recuperación ante fallos de registro sin alterar operaciones ya iniciadas.

## ADDED Requirements

### Requirement: Request audit begins before authentication and business processing
El sistema MUST asignar un ID de correlación único y registrar durablemente el inicio de cada solicitud HTTP antes de autenticación y lógica de negocio. Si el registro local falla, MUST intentar el mecanismo alternativo; si ambos fallan, MUST responder `503` sin iniciar el procesamiento.

#### Scenario: Local audit persistence succeeds
- **WHEN** llega una solicitud HTTP y el registro local está disponible
- **THEN** el sistema persiste `INICIADA` con su ID de correlación antes de procesar autenticación

#### Scenario: Local audit persistence fails and broker fallback succeeds
- **WHEN** falla el registro local inicial y RabbitMQ confirma la publicación alternativa del inicio
- **THEN** el procesamiento de la solicitud puede continuar con el mismo ID de correlación

#### Scenario: Both audit mechanisms fail before processing
- **WHEN** fallan el registro local inicial y la publicación alternativa a RabbitMQ
- **THEN** el sistema responde `503` y no ejecuta autenticación ni lógica de negocio

### Requirement: Completed requests record outcome and duration
El sistema MUST registrar para cada solicitud su resultado de autenticación, código HTTP y duración desde la recepción hasta completar la respuesta. Un fallo de auditoría posterior al inicio MUST NOT cambiar el resultado funcional.
Si falla la persistencia local del cierre, el servicio MUST intentar publicarlo directamente a RabbitMQ con el mismo ID de correlación y tipo `CIERRE`, independientemente del mecanismo usado para registrar el inicio.

#### Scenario: Request completes and audit close is persisted
- **WHEN** una solicitud termina después de registrar su inicio
- **THEN** el registro contiene resultado de autenticación, código HTTP y duración, asociado al mismo ID de correlación

#### Scenario: Local audit close fails and broker fallback succeeds
- **WHEN** falla la persistencia local del cierre y RabbitMQ confirma su publicación alternativa
- **THEN** el servicio conserva la respuesta funcional y publica `CIERRE` con el mismo ID de correlación y los datos del resultado

#### Scenario: Both audit close mechanisms fail
- **WHEN** falla la persistencia local del cierre y RabbitMQ no confirma su publicación alternativa
- **THEN** el servicio registra el error operativo y conserva la respuesta funcional; si el cierre no llega a Bitácora, el inicio queda disponible para identificarlo como incompleto

#### Scenario: Broker confirms an audit close
- **WHEN** RabbitMQ confirma la publicación alternativa de un cierre
- **THEN** esa confirmación no se interpreta como confirmación de persistencia en la bitácora central

### Requirement: Incomplete request records are identifiable
El sistema MUST identificar registros que continúan `INICIADA` sin cierre al superar un umbral holgadamente mayor que el timeout HTTP máximo, con margen suficiente para el procesamiento legítimo.

#### Scenario: Request exceeds incomplete threshold
- **WHEN** un registro `INICIADA` supera el umbral configurado sin evento de cierre
- **THEN** queda identificado como incompleto para revisión administrativa

### Requirement: Central audit records are delivered asynchronously
El sistema MUST replicar los registros locales hacia la bitácora central de forma asíncrona y reintentable. Las entregas repetidas MUST ser idempotentes por ID de correlación y tipo de evento; la bitácora MUST asociar inicio y cierre aunque lleguen fuera de orden.

#### Scenario: Central audit service is temporarily unavailable
- **WHEN** un registro local pendiente no puede centralizarse
- **THEN** permanece pendiente y se reintenta sin bloquear la respuesta de negocio ya producida

#### Scenario: Audit event is delivered more than once
- **WHEN** la bitácora central recibe más de una vez el mismo evento de auditoría
- **THEN** conserva un único evento lógico asociado a su ID de correlación

#### Scenario: Audit close arrives before start
- **WHEN** la bitácora central recibe un cierre antes del inicio con el mismo ID de correlación
- **THEN** conserva ambos eventos y los asocia cuando recibe el inicio

### Requirement: Administrator can search read-only request audit
El sistema MUST permitir al Administrador consultar una bitácora de solo lectura, paginada y filtrable por tiempo, servicio, código HTTP, usuario e ID de correlación. Los registros MUST excluir cuerpos de request/response, contraseñas y tokens.

#### Scenario: Administrator queries audit records
- **WHEN** un Administrador consulta la bitácora con filtros o paginación
- **THEN** recibe registros que coinciden con la consulta y muestran método, ruta sin parámetros sensibles, usuario/rol si existe, resultado, duración e ID de correlación

#### Scenario: Non-administrator queries audit records
- **WHEN** una persona que no tiene `ADMINISTRADOR` intenta consultar la bitácora
- **THEN** el sistema rechaza la consulta por permisos insuficientes

### Requirement: Audit records are retained during the academic project
El sistema MUST conservar los registros de bitácora durante todo el proyecto académico, sin permitir su borrado manual ni su purga automática en Etapa I.

#### Scenario: Audit records remain available
- **WHEN** un Administrador consulta registros creados durante el proyecto
- **THEN** el sistema los conserva y permite consultarlos mientras el proyecto esté en curso

#### Scenario: Audit deletion is not available
- **WHEN** un usuario intenta borrar manualmente un registro o se alcanza una política de purga automática
- **THEN** el sistema conserva el registro y no ofrece ni ejecuta su eliminación en Etapa I
