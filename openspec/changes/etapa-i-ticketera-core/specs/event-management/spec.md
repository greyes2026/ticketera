# Spec Delta

## Purpose

Define cómo Event Owners crean y administran sus eventos, cómo el público descubre eventos disponibles y cómo la publicación refleja la preparación confirmada del inventario.

## ADDED Requirements

### Requirement: Internal event existence verification
Eventos MUST exponer `GET /api/v1/internal/events/{eventId}/existence` como endpoint no público de acceso restringido. MUST autenticar la credencial de servicio compartida existente sin exigir JWT del usuario final; esta credencial no identifica individualmente al servicio emisor. El endpoint MUST verificar exclusivamente la existencia del evento, independientemente de su estado, sin comprobar visibilidad pública, permisos del usuario, publicación ni inventario.

#### Scenario: Existing event is verified
- **WHEN** una solicitud interna autenticada consulta la existencia de un evento, independientemente de su estado
- **THEN** Eventos responde `200 OK` con `eventId` igual al consultado y `exists: true`

#### Scenario: Nonexistent event is verified
- **WHEN** una solicitud interna autenticada consulta un evento inexistente
- **THEN** Eventos responde `404 EVENT_NOT_FOUND` con el mensaje `Evento no encontrado.` y el `correlationId` de la solicitud interna

### Requirement: Event Owner manages owned events
El sistema MUST permitir que un Event Owner cree y gestione eventos propios, mientras que un Administrador puede consultar e intervenir sobre cualquier evento. Un Event Owner MUST NOT modificar eventos de otro propietario.

La API MUST exponer `POST /api/v1/events` para crear borradores,
`GET /api/v1/events?page=1&size=20` para listarlos,
`GET /api/v1/events/{eventId}` para consultar su detalle,
`PUT /api/v1/events/{eventId}` para editar el evento y su oferta,
`PATCH /api/v1/events/{eventId}/description` para editar la descripción
después de una venta,
`POST /api/v1/events/{eventId}/publications` para iniciar la publicación,
`POST /api/v1/events/{eventId}/publication-retries` para reintentar una
publicación fallida,
`GET /api/v1/events/{eventId}/publication-status` para consultar su estado y
`POST /api/v1/events/{eventId}/unpublication` para despublicar y volver a
`BORRADOR`. Las operaciones protegidas MUST obtener la identidad del
propietario del JWT, no de un `ownerId` enviado por el cliente.
Las respuestas de error MUST incluir `code`, `message` y `correlationId`.
Requests o parámetros inválidos MUST responder `400 INVALID_REQUEST` con el
mensaje `Solicitud inválida.`; la falta o invalidez del JWT en operaciones
protegidas MUST responder `401 UNAUTHORIZED` con el mensaje
`Credenciales inválidas o ausentes.`; un usuario autenticado sin el rol
requerido MUST responder `403 FORBIDDEN` con el mensaje
`Permisos insuficientes.`.
Un evento inexistente y uno que el solicitante no está autorizado a consultar
o modificar MUST responder con el mismo `404 EVENT_NOT_FOUND`, el mensaje
`Evento no encontrado.` y el `correlationId` de la solicitud, sin revelar si el
evento existe.

#### Scenario: Event Owner creates a draft
- **WHEN** un Event Owner crea un evento con datos descriptivos y oferta válidos
- **THEN** el sistema crea el evento en estado `BORRADOR` y lo asocia al usuario autenticado
- **AND** la solicitud incluye nombre, descripción, tipo, `categoryId` del catálogo controlado, nombres de participantes, fecha y hora de inicio, ubicación y oferta de zonas
- **AND** responde `201 Created` con `eventId` y `status: "BORRADOR"`

#### Scenario: Administrator cannot create an event
- **WHEN** un Administrador autenticado envía `POST /api/v1/events`
- **THEN** Eventos responde `403 FORBIDDEN` con el mensaje `Permisos insuficientes.` y el `correlationId` de la solicitud
- **AND** no crea el evento

#### Scenario: Invalid event creation request
- **WHEN** el body de `POST /api/v1/events` falta, es JSON inválido o no cumple las validaciones del request
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea el evento

#### Scenario: Event creation omits required fields or has invalid field types
- **WHEN** a `POST /api/v1/events` le falta `name`, `description`, `type`, `categoryId`, `startsAt`, `location`, `participants` o `zones`, o un campo tiene un tipo incorrecto o una cadena obligatoria está vacía
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea el evento
- **AND** `participants` y `zones` pueden ser arrays vacíos

#### Scenario: Event creation references an unknown category
- **WHEN** el `categoryId` de `POST /api/v1/events` no identifica una categoría del catálogo controlado
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea el evento

#### Scenario: Event category belongs to the initial catalog
- **WHEN** un Event Owner crea o reemplaza un borrador
- **THEN** `categoryId` identifica una categoría existente: `MUSICA`, `DEPORTES`, `TEATRO`, `CONFERENCIAS` u `OTROS`

#### Scenario: Event creation has inconsistent zone structure
- **WHEN** una zona de `POST /api/v1/events` declara `NUMBERED` sin `seatNumbers` o `UNNUMBERED` sin `capacity`
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea el evento

#### Scenario: Event creation includes fields for the opposite zone type
- **WHEN** una zona de `POST /api/v1/events` declara `NUMBERED` e incluye `capacity`, o declara `UNNUMBERED` e incluye `seatNumbers`
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea el evento

#### Scenario: Event creation has unsupported zone type
- **WHEN** una zona de `POST /api/v1/events` no incluye `type` o su valor no es `NUMBERED` ni `UNNUMBERED`
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea el evento

#### Scenario: Event creation has invalid price or capacity
- **WHEN** una zona de `POST /api/v1/events` tiene `priceARS` ausente, no decimal positivo con exactamente dos posiciones decimales, o `capacity` ausente/no entero positivo para `UNNUMBERED`
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea el evento

#### Scenario: Event creation has invalid seat numbers
- **WHEN** una zona `NUMBERED` de `POST /api/v1/events` tiene `seatNumbers` vacío, valores no enteros positivos o duplicados dentro de la zona
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea el evento

#### Scenario: Event creation has invalid zone or participant names
- **WHEN** una zona de `POST /api/v1/events` tiene un `zoneId` ausente, vacío o de tipo incorrecto, o un elemento de `participants` no es una cadena no vacía
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea el evento

#### Scenario: Owner or administrator replaces a draft
- **WHEN** el propietario o un Administrador envía `PUT /api/v1/events/{eventId}` para un evento en `BORRADOR`
- **THEN** el request contiene el cuerpo completo de creación y reemplaza los datos editables y la oferta guardada
- **AND** la respuesta es `200 OK` con `eventId` y `status: "BORRADOR"`
- **AND** el propietario se conserva y no se recibe `ownerId` en el request

#### Scenario: Invalid draft replacement request
- **WHEN** el body de `PUT /api/v1/events/{eventId}` falta, es JSON inválido o no cumple las validaciones del request
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Draft replacement omits required fields or has invalid field types
- **WHEN** a `PUT /api/v1/events/{eventId}` le falta `name`, `description`, `type`, `categoryId`, `startsAt`, `location`, `participants` o `zones`, o un campo tiene un tipo incorrecto o una cadena obligatoria está vacía
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento
- **AND** `participants` y `zones` pueden ser arrays vacíos

#### Scenario: Event start timestamp does not use the required offset
- **WHEN** `startsAt` de `POST /api/v1/events` o `PUT /api/v1/events/{eventId}` no puede interpretarse como fecha y hora ISO 8601 con desplazamiento UTC exacto `-03:00`
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no crea ni modifica el evento
- **AND** no se exige que `startsAt` sea una fecha futura para guardar el borrador

#### Scenario: Draft replacement references an unknown category
- **WHEN** el `categoryId` de `PUT /api/v1/events/{eventId}` no identifica una categoría del catálogo controlado
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Draft replacement has inconsistent zone structure
- **WHEN** una zona de `PUT /api/v1/events/{eventId}` declara `NUMBERED` sin `seatNumbers` o `UNNUMBERED` sin `capacity`
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Draft replacement includes fields for the opposite zone type
- **WHEN** una zona de `PUT /api/v1/events/{eventId}` declara `NUMBERED` e incluye `capacity`, o declara `UNNUMBERED` e incluye `seatNumbers`
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Draft replacement has unsupported zone type
- **WHEN** una zona de `PUT /api/v1/events/{eventId}` no incluye `type` o su valor no es `NUMBERED` ni `UNNUMBERED`
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Draft replacement has invalid price or capacity
- **WHEN** una zona de `PUT /api/v1/events/{eventId}` tiene `priceARS` ausente, no decimal positivo con exactamente dos posiciones decimales, o `capacity` ausente/no entero positivo para `UNNUMBERED`
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Draft replacement has invalid seat numbers
- **WHEN** una zona `NUMBERED` de `PUT /api/v1/events/{eventId}` tiene `seatNumbers` vacío, valores no enteros positivos o duplicados dentro de la zona
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Draft replacement has invalid zone or participant names
- **WHEN** una zona de `PUT /api/v1/events/{eventId}` tiene un `zoneId` ausente, vacío o de tipo incorrecto, o un elemento de `participants` no es una cadena no vacía
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Replacing offer conflicts with event state
- **WHEN** el propietario o un Administrador envía `PUT /api/v1/events/{eventId}` cuando el evento no está en `BORRADOR`
- **THEN** Eventos responde `409 Conflict` con el código `EVENT_STATE_CONFLICT`, el mensaje `No se puede editar la oferta del evento en su estado actual.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Owner or administrator changes description after a sale
- **WHEN** el propietario o un Administrador envía `PATCH /api/v1/events/{eventId}/description` después de la primera venta
- **THEN** el request contiene únicamente `description` y la respuesta `200 OK` incluye `eventId` y el estado actual
- **AND** no se modifica la oferta ni el estado de publicación

#### Scenario: Invalid description update
- **WHEN** el request a `PATCH /api/v1/events/{eventId}/description` omite `description` o tiene formato inválido
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Event Owner accesses another owner's event
- **WHEN** un usuario con rol Event Owner accede a un evento que pertenece a otro propietario
- **THEN** si no tiene también el rol Administrador y consulta el detalle de un evento `PUBLICADO` cuyo inicio todavía no llegó, recibe exclusivamente el detalle público, sin `configurationVersion`, `zones`, oferta guardada ni disponibilidad
- **AND** si no tiene también el rol Administrador y no está autorizado a consultar el detalle, recibe `404 EVENT_NOT_FOUND` sin revelar si el evento existe
- **AND** la consulta del detalle público no concede permisos adicionales sobre otros endpoints protegidos, como el estado de publicación; la disponibilidad conserva las reglas de acceso de su endpoint específico
- **AND** si no tiene también el rol Administrador e intenta modificar el evento ajeno, se rechaza la operación sin alterar el recurso
- **AND** si también tiene rol Administrador, conserva las facultades de consulta y modificación que corresponden a dicho rol

#### Scenario: Publication status is restricted to owner and administrator
- **WHEN** una persona consulta `GET /api/v1/events/{eventId}/publication-status`
- **THEN** solo el propietario autenticado o un Administrador puede consultar el estado
- **AND** un usuario sin permiso recibe el mismo `404 EVENT_NOT_FOUND` que para un evento inexistente

#### Scenario: Event details follow visibility permissions
- **WHEN** una persona consulta `GET /api/v1/events/{eventId}`
- **THEN** una persona anónima o un Cliente puede consultar un evento `PUBLICADO` cuyo inicio todavía no llegó
- **AND** el propietario puede consultar sus propios eventos en cualquier estado, incluidos los pasados, y un Administrador puede consultar cualquier evento
- **AND** toda respuesta exitosa incluye los datos descriptivos del evento y estado
- **AND** la respuesta al propietario y al Administrador incluye además la última versión enviada a publicación (`null` si nunca se publicó) y la oferta actualmente guardada
- **AND** la versión es histórica y no necesariamente representa la oferta actualmente guardada; la respuesta no incluye disponibilidad actual
- **AND** un evento inexistente y uno que el solicitante no está autorizado a ver reciben la misma respuesta `404`, sin revelar eventos ajenos

#### Scenario: Administrator manages events globally
- **WHEN** un Administrador consulta o interviene sobre un evento de cualquier propietario
- **THEN** el sistema permite la operación dentro de las reglas de ciclo de vida del evento

#### Scenario: Event Owner and Administrator inspect saved offers
- **WHEN** un Event Owner consulta su borrador o un Administrador consulta cualquier borrador o evento con publicación fallida
- **THEN** el sistema muestra la oferta guardada para editarla si está en `BORRADOR` o revisar/reintentar su publicación si está en `ERROR_PUBLICACION`

### Requirement: Event information supports varied events
El sistema MUST representar tipo, categoría principal, participantes y ubicación por separado. Las categorías proceden del catálogo controlado `MUSICA`, `DEPORTES`, `TEATRO`, `CONFERENCIAS` y `OTROS`; los participantes son reutilizables y no se duplican por diferencias triviales de nombre. Los eventos del MVP ocurren en Argentina y sus horarios se expresan en hora local con desplazamiento `-03:00`.

#### Scenario: Event has distinct type and controlled category
- **WHEN** un Event Owner crea un evento
- **THEN** selecciona un tipo y una categoría principal independientes del catálogo controlado y puede asociar participantes reutilizables

#### Scenario: Participant is reused
- **WHEN** un Event Owner agrega un participante cuyo nombre ya existe tras normalizar mayúsculas y espacios
- **THEN** Eventos reutiliza el participante existente en lugar de crear un duplicado

#### Scenario: Event uses Argentina local time
- **WHEN** un Event Owner crea un evento del MVP
- **THEN** indica una ubicación en Argentina y fecha/hora interpretadas como hora local de esa ubicación con desplazamiento `-03:00`

### Requirement: Public event discovery
El sistema MUST exponer `GET /api/v1/events` con los parámetros obligatorios `page` y `size`, ambos enteros positivos, con página inicial `1`. El listado MUST ordenarse por fecha y hora de inicio ascendente. Una persona anónima o un Cliente MUST recibir solo eventos `PUBLICADO` cuyo inicio todavía no llegó. Un Event Owner autenticado MUST recibir además sus propios eventos `BORRADOR` y `ERROR_PUBLICACION`, sin ver los de otros propietarios, y todos sus eventos cuyo inicio ya pasó, cualquiera sea su estado. Un Administrador autenticado MUST poder consultar todos los eventos y estados. La respuesta MUST incluir `content`, `page`, `size`, `totalElements` y `totalPages`; cada resumen MUST incluir `eventId`, `name`, `type`, `categoryId`, `startsAt`, `location`, `participants` y `status`. `totalElements` MUST contar los eventos visibles coincidentes antes de paginar y `totalPages` MUST ser `0` si no hay resultados.

#### Scenario: Public or client lists upcoming events
- **WHEN** una persona anónima o un Cliente solicita una página del listado
- **THEN** recibe `200` con eventos `PUBLICADO` cuyo inicio aún no llegó, ordenados ascendentemente, y los metadatos de paginación
- **AND** cada resumen incluye identidad, tipo/categoría, fecha/hora, ubicación, participantes y estado

#### Scenario: Event Owner lists own drafts and errors
- **WHEN** un Event Owner autenticado consulta el listado de eventos
- **THEN** además de los eventos públicos recibe sus propios borradores y eventos con errores de publicación, pero no los borradores ni errores de otros propietarios
- **AND** la respuesta incluye metadatos de paginación y el estado de cada evento

#### Scenario: Event Owner lists own past events
- **WHEN** un Event Owner autenticado consulta el listado y tiene eventos cuyo inicio ya pasó
- **THEN** recibe sus propios eventos pasados cualquiera sea su estado, sin incluir eventos pasados de otros propietarios

#### Scenario: Administrator lists all events
- **WHEN** un Administrador autenticado consulta el listado de eventos
- **THEN** recibe todos los eventos y sus estados, incluidos borradores y errores de publicación, con los metadatos de paginación

#### Scenario: Invalid event list pagination
- **WHEN** falta `page` o `size` en `GET /api/v1/events`, o alguno no es un entero positivo
- **THEN** Eventos responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud
- **AND** no devuelve resultados parciales

#### Scenario: Public event details
- **WHEN** una persona anónima, un Cliente o un Event Owner no propietario (sin rol Administrador) consulta el detalle de un evento publicado y futuro
- **THEN** recibe sus datos descriptivos sin necesitar una cuenta
- **AND** la respuesta no incluye la oferta guardada ni la disponibilidad actual de asientos o cupos
- **AND** la respuesta no incluye `configurationVersion` ni `zones`

### Requirement: Publication waits for inventory readiness
El sistema MUST tratar la publicación como pendiente hasta que Entradas/Ventas confirme la creación del inventario para la versión de configuración solicitada. El evento MUST NOT ser visible públicamente antes de esa confirmación.

#### Scenario: Inventory provisioning succeeds
- **WHEN** Entradas/Ventas confirma el inventario de una versión de configuración pendiente
- **THEN** Eventos marca esa versión como `PUBLICADO` y permite su descubrimiento público
- **AND** registra en su outbox la notificación que habilita las compras en Entradas/Ventas

#### Scenario: Inventory provisioning fails
- **WHEN** Entradas/Ventas informa un fallo permanente de configuración
- **THEN** Eventos mantiene el evento no publicado y expone `ERROR_PUBLICACION` al propietario y al Administrador

#### Scenario: Duplicate offer identifiers fail inventory provisioning
- **WHEN** Entradas/Ventas procesa un comando de inicialización cuya oferta tiene `zoneId` duplicados o repite un número de asiento dentro de la misma zona
- **THEN** Entradas/Ventas rechaza la inicialización con `REJECTED / INVALID_CONFIGURATION`
- **AND** si el comando corresponde al intento vigente de publicación, Eventos conserva el evento en `ERROR_PUBLICACION`
- **AND** esta validación es defensiva: Eventos rechaza sincrónicamente los números de asiento duplicados al crear o editar un borrador, pero no rechaza sincrónicamente los `zoneId` duplicados

#### Scenario: Empty offer fails inventory provisioning
- **WHEN** el propietario o un Administrador publica un borrador cuya lista `zones` está vacía
- **THEN** Entradas/Ventas rechaza la inicialización con `REJECTED / INVALID_CONFIGURATION`
- **AND** Eventos mantiene el evento en `ERROR_PUBLICACION` para corregir la oferta
- **AND** la publicación se inicia sin rechazar sincrónicamente la solicitud

#### Scenario: Late successful inventory result
- **WHEN** Eventos recibe un `SUCCESS` tardío para la versión y el `attemptId` vigentes, incluso después de agotar reintentos o enviar el comando a la DLQ
- **THEN** marca la versión como `PUBLICADO`
- **AND** registra idempotentemente la notificación que habilita compras en Entradas/Ventas
- **AND** ignora resultados duplicados y resultados de versiones o intentos reemplazados

#### Scenario: Duplicate publish request for pending or published version
- **WHEN** se repite una solicitud de publicación para una versión ya pendiente o publicada
- **THEN** si la versión está pendiente, Eventos responde `202 Accepted` con el resultado existente sin incrementar la versión ni crear otro comando
- **AND** si la versión está publicada, Eventos responde `200 OK` con el resultado publicado existente sin iniciar otra publicación

#### Scenario: Event Owner or administrator starts publication
- **WHEN** el propietario o un Administrador envía `POST /api/v1/events/{eventId}/publications` para un borrador
- **THEN** Eventos incrementa la versión de configuración, registra el comando de inicialización y responde `202 Accepted` con `eventId`, `configurationVersion` y `status: "PENDIENTE_PUBLICACION"`

#### Scenario: Publish request conflicts with event state
- **WHEN** el propietario o un Administrador solicita publicar un evento que no está en `BORRADOR`, `PENDIENTE_PUBLICACION` ni `PUBLICADO`
- **THEN** Eventos responde `409 Conflict` con el código `EVENT_STATE_CONFLICT`, el mensaje `No se puede publicar el evento en su estado actual.` y el `correlationId` de la solicitud

### Requirement: Failed publication can be retried or corrected
Eventos MUST controlar un presupuesto de hasta tres reintentos lógicos automáticos con espera creciente, separado de las reentregas de RabbitMQ y los reenvíos del outbox. `TECHNICAL_ERROR` y un timeout después de confirmar y enrutar el comando son transitorios; `REJECTED` es permanente y no se reintenta automáticamente.

#### Scenario: Transient publication error is retried
- **WHEN** Entradas/Ventas informa `TECHNICAL_ERROR` para un `retryNumber` aún no resuelto
- **THEN** Eventos reintenta automáticamente con el mismo evento, versión e `attemptId`, incrementando `retryNumber` una sola vez

#### Scenario: Permanent publication error is not retried automatically
- **WHEN** Entradas/Ventas informa `REJECTED` por validación o configuración
- **THEN** el sistema no aplica reintentos automáticos y expone el error para corrección
- **AND** no permite reintentar manualmente la misma versión; la corrección requiere volver a `BORRADOR` y publicar una nueva versión

#### Scenario: Processing response times out
- **WHEN** no llega respuesta dentro del timeout configurable tras confirmar y enrutar un comando
- **THEN** Eventos cuenta una sola vez el timeout como fallo transitorio y reintenta con el mismo evento, versión e `attemptId`, incrementando `retryNumber`
- **AND** una reentrega de RabbitMQ o un reenvío del outbox no incrementa `retryNumber`

#### Scenario: Automatic retries are exhausted
- **WHEN** `TECHNICAL_ERROR` o timeouts consumen los tres reintentos automáticos
- **THEN** Eventos persiste `ERROR_PUBLICACION` y la copia del último comando a enviar a la DLQ en una misma transacción local
- **AND** el mensaje de la DLQ conserva `eventId`, `configurationVersion`, `attemptId` y `correlationId` del comando, con `retryNumber: 3`
- **AND** expone `PROCESSING_ERROR` si el último resultado fue `TECHNICAL_ERROR`, o `PUBLICATION_UNCONFIRMED` si el último envío agotó el timeout
- **AND** la DLQ no se reprocesa automáticamente
- **AND** el evento permanece en `ERROR_PUBLICACION` hasta recibir un `SUCCESS` válido del intento vigente o hasta que el propietario o un Administrador lo devuelva explícitamente a `BORRADOR` para corregirlo

#### Scenario: DLQ delivery is not confirmed or routed
- **WHEN** RabbitMQ no confirma o no enruta la copia del comando destinada a la DLQ
- **THEN** Eventos conserva pendiente en su outbox la entrega de esa copia y la reintenta con los mismos identificadores
- **AND** el evento permanece en `ERROR_PUBLICACION`
- **AND** el reenvío a la DLQ no consume reintentos lógicos ni vuelve a procesar automáticamente el comando de inicialización

#### Scenario: Duplicate or stale processing response
- **WHEN** Eventos recibe de nuevo un resultado ya procesado o uno de una versión o `attemptId` reemplazado
- **THEN** no repite transiciones ni incrementa `retryNumber`

#### Scenario: Late response does not double-count a timeout
- **WHEN** llega una respuesta tardía para un `retryNumber` cuyo timeout ya inició el reintento siguiente
- **THEN** la respuesta no consume otro reintento
- **AND** si es `SUCCESS` de la misma versión y del `attemptId` vigente, Eventos acepta el éxito aunque el `retryNumber` sea anterior al actual

#### Scenario: Retry failed version
- **WHEN** el propietario del evento o un Administrador solicita reintentar una publicación fallida por agotamiento de fallos transitorios, sin cambiar la configuración
- **THEN** Eventos inicia un nuevo `attemptId` con `retryNumber` igual a `0` y la misma versión de configuración
- **AND** conserva la misma correlación, registra el comando y responde `202 Accepted` con `eventId`, `configurationVersion`, `attemptId` y `status: "PENDIENTE_PUBLICACION"`

#### Scenario: Manual retry is not allowed after a permanent rejection
- **WHEN** el propietario o un Administrador solicita reintentar la misma versión después de un resultado `REJECTED`
- **THEN** Eventos responde `409 Conflict` con el código `EVENT_STATE_CONFLICT`, el mensaje `No se puede reintentar la publicación del evento en su estado actual.` y el `correlationId` de la solicitud
- **AND** no crea un nuevo intento
- **AND** el evento debe volver a `BORRADOR` para corregir su configuración y publicarse como una nueva versión

#### Scenario: Manual retry returns historical successful initialization
- **WHEN** se solicita un reintento manual con un nuevo `attemptId` para una inicialización cuya versión ya fue procesada exitosamente
- **THEN** Entradas/Ventas devuelve el resultado histórico `SUCCESS` sin repetir los cambios de inventario
- **AND** la respuesta incluye el nuevo `attemptId` y el `retryNumber: 0` del comando recibido

#### Scenario: Duplicate manual retry while pending
- **WHEN** se repite una solicitud de reintento mientras ya hay un intento pendiente para esa versión
- **THEN** Eventos responde `202 Accepted` con el intento pendiente existente y no crea otro comando en la outbox

#### Scenario: Manual retry conflicts with event state
- **WHEN** el propietario o un Administrador solicita reintentar la publicación de un evento que no está en `ERROR_PUBLICACION` y no tiene un reintento pendiente
- **THEN** Eventos responde `409 Conflict` con el código `EVENT_STATE_CONFLICT`, el mensaje `No se puede reintentar la publicación del evento en su estado actual.` y el `correlationId` de la solicitud

#### Scenario: Correct and republish
- **WHEN** el propietario o un Administrador devuelve un evento fallido a `BORRADOR`, corrige su oferta y vuelve a publicar
- **THEN** Eventos publica una nueva versión de configuración y no reutiliza la identidad de la versión anterior
- **AND** no acepta resultados tardíos del intento de publicación que quedó obsoleto al volver a `BORRADOR`

### Requirement: Initialization results are correlated and idempotent
Eventos MUST correlacionar cada resultado mediante la combinación exacta de `eventId`, `configurationVersion`, `attemptId` y `retryNumber`, y MUST procesarlo una sola vez.

#### Scenario: Duplicate or stale initialization result
- **WHEN** Eventos recibe un resultado duplicado, de una versión o intento reemplazado, o de un `retryNumber` anterior
- **THEN** los duplicados no repiten transiciones ni efectos, y los resultados de versiones o intentos reemplazados se ignoran
- **AND** los duplicados y los resultados de versiones o intentos reemplazados no incrementan `retryNumber`
- **AND** si el resultado de un `retryNumber` anterior es `SUCCESS` de la misma versión y el `attemptId` vigente, se aplica la regla de aceptación del éxito tardío, sin repetir efectos ni consumir otro reintento

### Requirement: Event offer changes are restricted after sales
El sistema MUST permitir editar la oferta solo en `BORRADOR`. Un evento publicado sin ventas puede volver a `BORRADOR` solo tras confirmar el cierre efectivo de ventas en Entradas/Ventas; después de la primera venta, el evento no puede despublicarse y solo su descripción puede modificarse.

#### Scenario: Unpublish event without sales
- **WHEN** el propietario o un Administrador solicita despublicar un evento sin ventas
- **THEN** Eventos solo lo oculta del listado público y lo devuelve a `BORRADOR` después de recibir de Entradas/Ventas la confirmación del cierre efectivo de ventas
- **AND** responde `200 OK` con `eventId`, la última `configurationVersion` y `status: "BORRADOR"`
- **AND** si el resultado del cierre es incierto por timeout o respuesta técnica `500`/`503` del endpoint interno, Eventos conserva el evento como `PUBLICADO`
- **AND** ante resultado incierto responde `503 SALES_CLOSE_UNCONFIRMED`

#### Scenario: Reject unpublish after a sale
- **WHEN** alguien intenta despublicar un evento con al menos una venta
- **THEN** el sistema rechaza la operación y el evento permanece publicado
- **AND** responde `409 EVENT_HAS_SALES`

#### Scenario: Repeat unpublication for a draft
- **WHEN** el propietario o un Administrador solicita despublicar un evento que ya está en `BORRADOR`
- **THEN** Eventos responde `200 OK` con `eventId` y `status: "BORRADOR"` sin volver a solicitar el cierre

#### Scenario: Return failed publication to draft
- **WHEN** el propietario o un Administrador solicita despublicar un evento en `ERROR_PUBLICACION`
- **THEN** Eventos lo devuelve a `BORRADOR` y responde `200 OK` con `eventId`, la última `configurationVersion` y `status: "BORRADOR"`
- **AND** no solicita el cierre de ventas a Entradas/Ventas
- **AND** ignora cualquier resultado tardío del intento fallido

#### Scenario: Reject unpublication in incompatible states
- **WHEN** el propietario o un Administrador solicita despublicar un evento en `PENDIENTE_PUBLICACION` o `FINALIZADO`
- **THEN** Eventos responde `409 Conflict` con el código `EVENT_STATE_CONFLICT`, el mensaje `No se puede despublicar el evento en su estado actual.` y el `correlationId` de la solicitud
- **AND** no modifica el evento

#### Scenario: Concurrent purchase wins over unpublish
- **WHEN** una compra se confirma antes de que Entradas/Ventas pueda cerrar las ventas para despublicar esa versión
- **THEN** Entradas/Ventas rechaza el cierre y Eventos conserva el evento publicado

#### Scenario: Unpublish wins over concurrent purchase
- **WHEN** Entradas/Ventas cierra las ventas de una versión sin ventas antes de que se confirme una compra concurrente
- **THEN** rechaza la compra y Eventos devuelve el evento a `BORRADOR` tras confirmar el cierre

#### Scenario: Unpublish close request has an uncertain result
- **WHEN** Eventos no recibe respuesta a tiempo o recibe una respuesta técnica `500`/`503` del endpoint interno al solicitar el cierre de ventas
- **THEN** considera incierto el resultado, responde `503 SALES_CLOSE_UNCONFIRMED` y conserva el evento como `PUBLICADO`
- **AND** no interpreta automáticamente el resultado como un rechazo del cierre ni confirma la transición a `BORRADOR`

#### Scenario: Local persistence fails after sales close
- **WHEN** Entradas/Ventas confirma el cierre con `200 CLOSED`, pero Eventos falla al persistir la transición local a `BORRADOR`
- **THEN** Eventos responde al solicitante con `500 INTERNAL_ERROR`, no informa que la despublicación fue exitosa y conserva el evento como `PUBLICADO`
- **AND** ante una nueva solicitud explícita de despublicación para la misma versión operativa, Entradas/Ventas responde `200 CLOSED` sin reabrir las ventas y Eventos puede persistir la transición a `BORRADOR`

#### Scenario: Restrict edits after a sale
- **WHEN** un usuario intenta cambiar título, tipo, categoría, participantes, fecha, horario, ubicación, precios o inventario después de la primera venta
- **THEN** el sistema rechaza el cambio y permite únicamente modificar la descripción

### Requirement: Event sales close at start time
El sistema MUST dejar de permitir nuevas ventas cuando llega la fecha y hora local de inicio del evento. `FINALIZADO` MUST derivarse de ese momento sin requerir una transición programada.

#### Scenario: Event reaches its start time
- **WHEN** llega la fecha y hora local de inicio de un evento
- **THEN** deja de aparecer en el listado público de venta y no admite nuevas compras

#### Scenario: Buyer retains past event ticket access
- **WHEN** un cliente consulta una compra de un evento que ya comenzó
- **THEN** puede seguir accediendo a sus tickets e instantánea de compra
