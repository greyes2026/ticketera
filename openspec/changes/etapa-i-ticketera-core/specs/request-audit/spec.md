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

#### Scenario: Correlation of an authenticated internal request
- **WHEN** un servicio realiza una solicitud HTTP interna con `X-Parent-Correlation-Id` y el receptor valida la credencial de servicio
- **THEN** el receptor genera un `correlationId` propio y registra el valor recibido como `parentCorrelationId` en `CIERRE`
- **AND** el emisor envía en esa cabecera el ID de correlación de su solicitud
- **AND** registra `INICIADA` antes de autenticar y no incluye el padre ni la credencial de servicio en ese inicio

#### Scenario: Untrusted internal correlation
- **WHEN** una solicitud a una ruta interna incluye `X-Parent-Correlation-Id` pero la credencial de servicio falta o es inválida
- **THEN** el receptor rechaza la solicitud y no registra el valor recibido como padre; `parentCorrelationId` es `null`
- **AND** un JWT de usuario por sí solo no acredita el origen interno

#### Scenario: Correlation header on a public route
- **WHEN** una solicitud a una ruta pública incluye `X-Parent-Correlation-Id`
- **THEN** el receptor ignora esa cabecera y registra `parentCorrelationId: null` en `CIERRE`

### Requirement: Authentication outcomes use a fixed vocabulary
El sistema MUST registrar `authenticationResult` en cada `CIERRE` usando únicamente `AUTHENTICATED`, `UNAUTHENTICATED` o `NOT_REQUIRED`.

#### Scenario: Authentication result matches request authentication
- **WHEN** el servicio registra el cierre de una solicitud HTTP
- **THEN** usa `AUTHENTICATED` si las credenciales se validaron correctamente, incluso cuando la autorización posterior responde `403`
- **AND** usa `UNAUTHENTICATED` si faltan credenciales o son inválidas en una ruta que requiere autenticación
- **AND** usa `NOT_REQUIRED` si la ruta no requiere autenticación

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

### Requirement: Central persistence is acknowledged to producers
Bitácora MUST enviar un ACK de aplicación después de persistir cada evento, incluso si ya estaba persistido. El ACK MUST identificar al servicio emisor, `correlationId` y `eventType`, y enviarse a una cola durable de confirmaciones de ese servicio. El emisor MUST mantener el evento pendiente en su outbox hasta procesar el ACK correspondiente.

#### Scenario: Central persistence is acknowledged to the producer
- **WHEN** Bitácora persiste un evento recibido
- **THEN** envía un ACK de aplicación con `service`, `correlationId` y `eventType` a la cola durable de confirmaciones del servicio emisor
- **AND** el emisor marca como centralizado únicamente el evento de outbox que coincide con esos campos

#### Scenario: Audit event is delivered more than once
- **WHEN** la bitácora central recibe más de una vez el mismo evento de auditoría
- **THEN** conserva un único evento por combinación de `service`, `correlationId` y `eventType`
- **AND** vuelve a enviar el ACK de aplicación correspondiente


#### Scenario: Audit close arrives before start
- **WHEN** la bitácora central recibe un cierre antes del inicio con el mismo ID de correlación
- **THEN** conserva ambos eventos y los asocia cuando recibe el inicio

#### Scenario: Application acknowledgement is lost
- **WHEN** el emisor no recibe el ACK de aplicación de un evento que Bitácora ya persistió
- **THEN** conserva el evento pendiente en su outbox y lo reintenta
- **AND** Bitácora deduplica el evento repetido y vuelve a enviar el ACK correspondiente

### Requirement: Administrator can search read-only request audit
El sistema MUST exponer `GET /api/v1/admin/audit-logs` para que un Administrador consulte una bitácora de solo lectura mediante JWT enviado con esquema Bearer. La consulta MUST aceptar los filtros opcionales `from`, `to`, `service`, `httpStatus`, `userId` y `correlationId`. `from` y `to` MUST filtrar inclusivamente por `occurredAt` en ISO 8601 con desplazamiento UTC explícito; `httpStatus` y `userId` filtran eventos `CIERRE`. Los parámetros `page` y `size` MUST ser enteros positivos obligatorios; `page` MUST comenzar en `1`. Los resultados MUST ordenarse cronológicamente en forma descendente, del registro más reciente al más antiguo. La respuesta MUST incluir `content`, `page`, `size`, `totalElements` y `totalPages`. `content` MUST ser un array de eventos independientes, sin agregación entre `INICIADA` y `CIERRE`. Cada elemento MUST incluir `correlationId`, `eventType`, `service` y `occurredAt`. Un elemento `INICIADA` MUST incluir `method` y `path` sin query string. Un elemento `CIERRE` MUST incluir `parentCorrelationId`, `authenticationResult`, `httpStatus` y `durationMs`; MUST incluir `userId` y `roles` cuando existan, y `parentCorrelationId` MUST ser `null` si no existe un padre validado. `page` MUST representar la página solicitada; `size`, la cantidad máxima de elementos en `content`; `totalElements`, el total de eventos coincidentes antes de paginar; y `totalPages`, la cantidad de páginas necesarias, con valor `0` cuando no haya coincidencias. Los registros MUST excluir cuerpos de request/response, contraseñas y tokens.

#### Scenario: Administrator queries audit records
- **WHEN** un Administrador envía `GET /api/v1/admin/audit-logs` con `Authorization` Bearer válido y filtros o parámetros `page` y `size` válidos
- **THEN** recibe `200` con `content`, `page`, `size`, `totalElements` y `totalPages`, mostrando los registros coincidentes en orden cronológico descendente
- **AND** cada registro incluye los campos comunes y los específicos de su tipo, y no contiene cuerpos de solicitudes o respuestas, contraseñas ni tokens
- **AND** `totalElements` cuenta todos los eventos coincidentes antes de paginar; `totalPages` refleja las páginas necesarias y es `0` si no hay coincidencias

#### Scenario: Audit events are returned independently
- **WHEN** la consulta encuentra eventos `INICIADA` y `CIERRE` correspondientes a la misma solicitud
- **THEN** cada evento aparece como un elemento independiente de `content`, sin agregación entre ellos

#### Scenario: Invalid audit query parameters
- **WHEN** un Administrador envía filtros o parámetros de paginación inválidos a `GET /api/v1/admin/audit-logs`
- **THEN** el sistema responde `400` con el código `INVALID_REQUEST`

#### Scenario: Audit query without valid authentication
- **WHEN** una persona consulta `GET /api/v1/admin/audit-logs` sin JWT o con un JWT inválido
- **THEN** el sistema responde `401` con el código `UNAUTHORIZED`

#### Scenario: Non-administrator queries audit records
- **WHEN** una persona autenticada que no tiene `ADMINISTRADOR` consulta `GET /api/v1/admin/audit-logs`
- **THEN** el sistema responde `403` con el código `FORBIDDEN`

### Requirement: Audit records are retained during the academic project
El sistema MUST conservar los registros de bitácora durante todo el proyecto académico, sin permitir su borrado manual ni su purga automática en Etapa I.

#### Scenario: Audit records remain available
- **WHEN** un Administrador consulta registros creados durante el proyecto
- **THEN** el sistema los conserva y permite consultarlos mientras el proyecto esté en curso

#### Scenario: Audit deletion is not available
- **WHEN** un usuario intenta borrar manualmente un registro o se alcanza una política de purga automática
- **THEN** el sistema conserva el registro y no ofrece ni ejecuta su eliminación en Etapa I
