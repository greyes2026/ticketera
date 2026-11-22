# Spec Delta

## Purpose

Define cómo se configura y consulta el inventario de entradas, cómo se procesan compras concurrentes sin excederlo y cómo los clientes reciben y consultan sus tickets.

## ADDED Requirements

### Requirement: Inventory supports numbered seats and general zones
Entradas/Ventas MUST crear inventario para una versión de evento con asientos numerados individuales, zonas generales con cupo limitado, o ambas modalidades. Cada sector/zona MUST tener un precio en ARS.

#### Scenario: Provision mixed inventory
- **WHEN** Entradas/Ventas recibe una configuración válida de un evento con asientos numerados y zonas generales
- **THEN** crea el inventario de ambas modalidades asociado al evento y a la versión de configuración

#### Scenario: Reject duplicate zone or seat identifiers
- **WHEN** Entradas/Ventas recibe una configuración con `zoneId` duplicados o números de asiento repetidos dentro de una misma zona
- **THEN** rechaza la inicialización con `REJECTED / INVALID_CONFIGURATION` sin exponer inventario parcial

#### Scenario: Reject inventory initialization without zones
- **WHEN** Entradas/Ventas recibe un comando de inicialización cuya lista `zones` está vacía
- **THEN** rechaza la inicialización con `REJECTED / INVALID_CONFIGURATION` sin exponer inventario

#### Scenario: Duplicate inventory provisioning command
- **WHEN** Entradas/Ventas recibe nuevamente un comando de aprovisionamiento para el mismo evento y versión
- **THEN** devuelve el resultado existente sin duplicar asientos, zonas ni cupos

#### Scenario: Replace inventory configuration atomically
- **WHEN** Entradas/Ventas recibe una nueva versión válida para un evento sin ventas
- **THEN** sustituye íntegramente el inventario operativo por esa versión en una operación atómica
- **AND** si la sustitución falla, conserva intacta la configuración operativa anterior

#### Scenario: Reject inventory replacement after sales
- **WHEN** Entradas/Ventas recibe una nueva versión para un evento con ventas existentes
- **THEN** rechaza la inicialización sin modificar inventario ni compras

### Requirement: Public availability reflects current inventory
El sistema MUST permitir consultar sin autenticación `GET /api/v1/events/{eventId}/availability`, sin parámetros de consulta, para obtener los precios y la disponibilidad de eventos futuros con inventario inicializado correctamente e identificar la versión consultada. La respuesta `200` MUST incluir `eventId`, `configurationVersion`, `seats` y `zones`. Cada elemento de `seats` MUST incluir `zoneId`, `seatNumber` y `price`; un asiento MUST identificarse por la combinación de `zoneId` y `seatNumber`, sin `seatId` opaco. Cada elemento de `zones` MUST incluir `zoneId`, `availableQuantity` y `price`. Los precios MUST representarse como cadenas decimales en ARS con dos posiciones. Las listas MUST ser vacías cuando no haya elementos disponibles de la modalidad correspondiente. La disponibilidad MUST estar habilitada desde la inicialización local exitosa, sin depender de que Eventos procese `SUCCESS` o marque el evento `PUBLICADO`; esto no implica descubrimiento público ni habilita compras.

#### Scenario: Availability for numbered and general admission
- **WHEN** una persona envía `GET /api/v1/events/{eventId}/availability` para un evento futuro cuyo inventario se inicializó exitosamente, aunque Eventos todavía no haya procesado `SUCCESS` ni marcado el evento como `PUBLICADO`
- **THEN** recibe `200` con `eventId`, `configurationVersion`, `seats` y `zones`, incluyendo los asientos numerados disponibles y el cupo disponible por zona con precios ARS
- **AND** cada asiento se identifica por `zoneId` y `seatNumber`

#### Scenario: Availability before sale activation
- **WHEN** una persona consulta la disponibilidad después de que Entradas/Ventas inicializa exitosamente el inventario, pero antes de que Eventos procese el `SUCCESS` o Entradas/Ventas procese la notificación de publicación efectiva, mientras el evento siga siendo futuro (`now < startsAt`)
- **THEN** recibe la disponibilidad del inventario inicializado
- **AND** Entradas/Ventas todavía no acepta compras para esa versión

#### Scenario: Initial inventory initialization fails
- **WHEN** falla la inicialización del inventario y todavía no existe una versión operativa
- **THEN** Entradas/Ventas no expone inventario parcial y la consulta de disponibilidad verifica la existencia del evento según las reglas de verificación interna

#### Scenario: Replacement inventory initialization fails
- **WHEN** falla la sustitución de una versión operativa por una nueva versión
- **THEN** Entradas/Ventas conserva y sigue ofreciendo la versión operativa anterior completa y su disponibilidad
- **AND** no expone parcialmente la configuración fallida

#### Scenario: Availability outside sale window
- **WHEN** se consulta la disponibilidad de un evento sin inventario inicializado con éxito o cuya hora de inicio ya llegó
- **THEN** el sistema no ofrece inventario comprable
- **AND** si existe una versión de inventario operativa y `now >= startsAt`, Entradas/Ventas responde `409 EVENT_ALREADY_STARTED` con el mensaje `El evento ya comenzó.` y el `correlationId` de la solicitud de disponibilidad
- **AND** si no existe una versión operativa, se aplica el flujo existente de verificación de existencia

#### Scenario: Event does not exist for availability
- **WHEN** una persona consulta `GET /api/v1/events/{eventId}/availability`, no hay versión operativa y Eventos confirma que el `eventId` no existe
- **THEN** Entradas/Ventas responde `404` con el código `EVENT_NOT_FOUND` y el mensaje `Evento no encontrado.`
- **AND** incluye el `correlationId` correspondiente a la solicitud

#### Scenario: Inventory is not initialized for availability
- **WHEN** una persona consulta `GET /api/v1/events/{eventId}/availability`, no hay versión operativa y Eventos confirma que el evento existe
- **THEN** Entradas/Ventas responde `409` con el código `INVENTORY_NOT_INITIALIZED` y el mensaje `El inventario del evento todavía no está inicializado.`
- **AND** incluye el `correlationId` correspondiente a la solicitud

### Requirement: Event existence verification
Al consultar disponibilidad, Entradas/Ventas MUST usar la versión operativa local y las reglas existentes cuando esta exista, incluida la versión anterior si falla una sustitución, sin consultar a Eventos. Si no tiene versión operativa, MUST consultar `GET /api/v1/internal/events/{eventId}/existence` en Eventos usando la credencial de servicio compartida existente, sin JWT del usuario final. Durante una compra, si no hay inventario operativo local, Entradas/Ventas MUST realizar la misma consulta interna usando `X-Service-Token` y sin JWT del usuario final. La consulta verifica únicamente la existencia, independientemente del estado del evento.

#### Scenario: Existing event without operational inventory
- **WHEN** no hay versión operativa y Eventos responde `200` válido con `exists: true` y el `eventId` consultado
- **THEN** Entradas/Ventas responde `409 INVENTORY_NOT_INITIALIZED` con el mensaje `El inventario del evento todavía no está inicializado.` y el `correlationId` de la solicitud original

#### Scenario: Nonexistent event without operational inventory
- **WHEN** no hay versión operativa y Eventos responde un `404` válido correspondiente al error `EVENT_NOT_FOUND` del endpoint interno
- **THEN** Entradas/Ventas responde `404 EVENT_NOT_FOUND` con el mensaje `Evento no encontrado.` y el `correlationId` de la solicitud original
- **AND** no interpreta cualquier otro `404` como inexistencia

#### Scenario: Event existence cannot be verified
- **WHEN** no hay versión operativa y la consulta interna agota el tiempo de espera, falla la conexión, se rechaza la credencial o se recibe una respuesta inesperada o inválida
- **THEN** Entradas/Ventas responde `503 SERVICE_UNAVAILABLE` con el mensaje `No se pudo verificar la existencia del evento.` y el `correlationId` de la solicitud original
- **AND** no afirma si el evento existe ni expone credenciales o detalles internos

#### Scenario: Operational inventory avoids existence verification
- **WHEN** se consulta disponibilidad y Entradas/Ventas tiene una versión de inventario operativa, incluso la anterior tras una sustitución fallida
- **THEN** aplica las reglas de disponibilidad existentes con el inventario local sin consultar la existencia a Eventos

### Requirement: Purchase input and authority
Entradas/Ventas MUST permitir que un Cliente autenticado compre entradas para un evento mediante `POST /api/v1/purchases`. La identidad y los precios se obtienen respectivamente del JWT y del inventario vigente. Una compra exitosa MUST responder `201 Created` con la compra y sus tickets.

#### Scenario: Valid purchase selection
- **WHEN** un Cliente autenticado envía `POST /api/v1/purchases` con una `Idempotency-Key` no vacía y un request con `eventId`, `configurationVersion`, arrays `seats` y `zones` y al menos un ítem
- **THEN** cada asiento usa `{zoneId, seatNumber}` y cada zona `{zoneId, quantity}`; los arrays pueden estar vacíos individualmente, pero no ambos, y no incluyen `userId` ni precios
- **AND** Entradas/Ventas valida selección, versión y precios desde su inventario y responde `201 Created` con `purchaseId`, `purchasedAt`, `totalPaid` y tickets con snapshots del evento, `zoneId` y `pricePaid`
- **AND** cada ticket incluye `ticketId`, `eventName`, `eventDateTime` y `location`, e incluye `seatNumber` solo para asientos numerados

#### Scenario: Invalid purchase request
- **WHEN** el request tiene campos obligatorios ausentes, tipos o valores inválidos, ítems duplicados, selección vacía, o falta la cabecera `Idempotency-Key`
- **THEN** Entradas/Ventas responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` actual
- **AND** no inicia la operación ni consume la clave de idempotencia

#### Scenario: Purchase without operational inventory
- **WHEN** un Cliente envía `POST /api/v1/purchases` para un `eventId` sin inventario operativo local en Entradas/Ventas
- **THEN** Entradas/Ventas consulta `GET /api/v1/internal/events/{eventId}/existence` usando la credencial de servicio compartida existente mediante `X-Service-Token`, sin JWT del usuario final
- **AND** si Eventos responde `200` válido con `exists: true` y el `eventId` consultado, Entradas/Ventas responde `409 SALE_NOT_OPEN` con el mensaje `Las ventas del evento no están abiertas.` y el `correlationId` de la solicitud
- **AND** si Eventos responde un `404` válido correspondiente a `EVENT_NOT_FOUND` de ese endpoint interno, Entradas/Ventas responde `404 EVENT_NOT_FOUND` con el mensaje `Evento no encontrado.` y el `correlationId` de la solicitud
- **AND** ante timeout, error de conexión, rechazo de credencial o respuesta inesperada o inválida, Entradas/Ventas responde `503 SERVICE_UNAVAILABLE` con el mensaje `No se pudo verificar la existencia del evento.` y el `correlationId` de la solicitud, sin crear compras ni modificar inventario

#### Scenario: Purchase without valid authentication
- **WHEN** una persona envía `POST /api/v1/purchases` sin JWT o con un JWT inválido
- **THEN** Entradas/Ventas responde `401 UNAUTHORIZED` con el mensaje `Credenciales inválidas o ausentes.` y el `correlationId` de la solicitud

#### Scenario: Non-client attempts a purchase
- **WHEN** una persona autenticada sin rol `CLIENTE` envía `POST /api/v1/purchases`
- **THEN** Entradas/Ventas responde `403 FORBIDDEN` con el mensaje `Permisos insuficientes.` y el `correlationId` de la solicitud
- **AND** no inicia la operación ni modifica el inventario

#### Scenario: Stale inventory version
- **WHEN** una solicitud de compra usa una versión de configuración anterior a la vigente
- **THEN** Entradas/Ventas responde `409 CONFIGURATION_VERSION_MISMATCH` con el mensaje `La versión de inventario no está vigente.`
- **AND** no modifica el inventario y permite al Cliente volver a consultar disponibilidad

### Requirement: Purchases preserve inventory integrity
El sistema MUST confirmar una compra de forma atómica: si cualquier ítem no está disponible, falla cualquier validación o el pago se rechaza, no se crea una compra parcial ni se modifica el inventario; un rechazo de pago tampoco emite tickets. Una compra exitosa MUST reducir disponibilidad una sola vez.

#### Scenario: Concurrent purchase of the same numbered seat
- **WHEN** dos solicitudes concurrentes intentan comprar el mismo asiento disponible
- **THEN** como máximo una compra se confirma y el asiento no se vende dos veces

#### Scenario: Concurrent purchase of the last general-admission places
- **WHEN** solicitudes concurrentes compiten por un cupo general cuyo total solicitado supera la disponibilidad restante
- **THEN** se confirman únicamente las compras completas que caben dentro del cupo, se rechazan completas las demás y nunca se excede la capacidad

#### Scenario: One item is unavailable in a multi-item purchase
- **WHEN** una solicitud contiene varios ítems y al menos uno dejó de estar disponible
- **THEN** Entradas/Ventas responde `409 INVENTORY_UNAVAILABLE` con el mensaje `Una parte de la selección no está disponible.` e identifica los ítems en conflicto en `details`
- **AND** cada asiento en conflicto se representa con `zoneId` y `seatNumber`, y cada zona con `zoneId`, `requestedQuantity` y `availableQuantity`
- **AND** no se crea ninguna compra ni se modifica el inventario, aunque otros ítems del pedido estén disponibles

### Requirement: Purchases and sale closure are coordinated
Entradas/Ventas MUST verificar en la transacción que las ventas estén abiertas para el evento y la versión, y coordinar esa verificación con el cierre efectivo de ventas. El cierre MUST comprobar y cambiar el estado atómicamente solo si todavía no existen ventas.

#### Scenario: Purchase before sale activation
- **WHEN** un Cliente intenta comprar antes de que Entradas/Ventas procese la notificación de publicación efectiva, independientemente de que Eventos haya procesado `SUCCESS` o marcado el evento como `PUBLICADO`
- **THEN** Entradas/Ventas responde HTTP `409` con código `SALE_NOT_OPEN` y el mensaje `Las ventas del evento no están abiertas.`
- **AND** no crea compras ni modifica inventario

#### Scenario: New purchase at or after event start
- **WHEN** un Cliente solicita una nueva compra para una versión operativa al llegar el inicio del evento o después (`now >= startsAt`)
- **THEN** Entradas/Ventas responde `409 SALE_NOT_OPEN` con el mensaje `Las ventas del evento no están abiertas.` y el `correlationId` de la solicitud
- **AND** no crea compras ni modifica inventario

#### Scenario: Purchase and sale closure compete
- **WHEN** una compra y el cierre de ventas de la misma versión se ejecutan concurrentemente
- **THEN** si la transacción de compra queda confirmada primero, se rechaza el cierre
- **AND** si se confirma el cierre primero, Entradas/Ventas rechaza la compra con `409 SALE_NOT_OPEN` y el mensaje `Las ventas del evento no están abiertas.`, sin modificar inventario

#### Scenario: Internal sale closure requires service and user authorization
- **WHEN** Eventos solicita el cierre efectivo de ventas
- **THEN** Entradas/Ventas procesa la solicitud solo si contiene un JWT válido con rol `EVENT_OWNER` o `ADMINISTRADOR` y la credencial de servicio válida
- **AND** rechaza credenciales ausentes o inválidas sin cerrar las ventas

### Requirement: Purchase attempts are idempotent
Entradas/Ventas MUST asociar cada `Idempotency-Key` al Cliente y al contenido de la solicitud, preservar indefinidamente el resultado funcional y evitar la ejecución duplicada. Una clave reutilizada con distinto contenido MUST responder `409 IDEMPOTENCY_KEY_REUSED` sin alterar el resultado original.

#### Scenario: Retry with same key and payload
- **WHEN** el mismo Cliente repite una solicitud con la misma clave y el mismo contenido
- **THEN** el sistema devuelve el resultado previamente guardado, exitoso o rechazado, sin crear otra compra, descontar nuevamente inventario ni emitir tickets duplicados
- **AND** devuelve ese resultado aun cuando el evento haya comenzado, sin reevaluar la ventana de venta

#### Scenario: Reuse key with different payload
- **WHEN** el mismo Cliente reutiliza una clave con contenido diferente
- **THEN** el sistema responde HTTP `409 Conflict` con el código `IDEMPOTENCY_KEY_REUSED` y el mensaje `La clave de idempotencia ya fue utilizada con otro contenido.`
- **AND** no crea otra compra, no modifica el inventario, no vuelve a evaluar el pago y conserva intacto el resultado original

#### Scenario: Retry while the original request is processing
- **WHEN** el mismo Cliente repite una solicitud con la misma clave y contenido mientras la solicitud original sigue en procesamiento, incluso si ambas solicitudes llegan simultáneamente
- **THEN** solo una solicitud inicia la compra y la otra espera a que finalice para recibir el resultado guardado
- **AND** no se repiten la compra, la evaluación del pago ni el descuento del inventario
- **AND** si se alcanza el límite de espera antes del timeout HTTP de la solicitud, responde `202 Accepted` con el código `IDEMPOTENCY_REQUEST_IN_PROGRESS`, el mensaje `La solicitud con esta clave aún está en procesamiento.`, el `correlationId` actual y la cabecera `Retry-After`
- **AND** la solicitud original continúa en procesamiento y la repetición no inicia otra operación
- **AND** el Cliente vuelve a intentar con la misma clave y contenido después del intervalo indicado, sin iniciar otra operación

#### Scenario: Different clients use same key
- **WHEN** dos Clientes distintos presentan la misma cadena como clave de idempotencia
- **THEN** cada clave se trata dentro del ámbito de su propio Cliente como operación independiente, sin conflicto ni acceso al resultado del otro

#### Scenario: Retry after the original result was completed
- **WHEN** el mismo Cliente repite una solicitud con la misma clave y contenido después de completarse la operación original
- **THEN** el sistema devuelve el resultado original conservado sin expiración automática y no ejecuta nuevamente la operación

### Requirement: Simulated payment does not sell inventory on rejection
El sistema MUST simular el pago en servidor, aprobarlo por defecto en funcionamiento normal y permitir un rechazo determinista solo en pruebas o desarrollo. Un rechazo MUST conservar el resultado idempotente sin crear una compra ni alterar inventario.

#### Scenario: Simulated payment approval
- **WHEN** el pago simulado aprueba una solicitud con inventario disponible
- **THEN** la compra se confirma y se emiten los tickets correspondientes

#### Scenario: Controlled simulated payment rejection
- **WHEN** el entorno de pruebas activa el rechazo controlado para una solicitud válida
- **THEN** Entradas/Ventas responde `422 PAYMENT_REJECTED` con el mensaje `El pago fue rechazado.` y el `correlationId` de la solicitud
- **AND** no crea una compra, no altera inventario y no emite tickets
- **AND** un reintento con la misma `Idempotency-Key` y contenido devuelve el mismo rechazo sin volver a evaluar el pago ni ejecutar nuevamente la operación

### Requirement: Clients can retrieve their own purchases and tickets
El sistema MUST emitir un ticket digital identificable por cada asiento vendido o unidad de zona y permitir a un Cliente consultar solo sus propias compras y tickets, incluidos los datos históricos de la compra.

#### Scenario: Successful purchase issues tickets
- **WHEN** se confirma una compra
- **THEN** el Cliente recibe `201 Created` con `purchaseId`, `purchasedAt`, `totalPaid` y los tickets emitidos con instantánea de nombre del evento, fecha, ubicación, `zoneId` y precio pagado
- **AND** cada ticket incluye `seatNumber` solo para asiento numerado

#### Scenario: Client lists purchase history
- **WHEN** un Cliente con JWT válido envía `GET /api/v1/purchases?page=1&size=20`
- **THEN** recibe `200` con sus compras resumidas en `content`, ordenadas por fecha de compra descendente, y los metadatos `page`, `size`, `totalElements` y `totalPages`
- **AND** `page` y `size` son enteros positivos obligatorios, `page` comienza en `1`, `totalElements` cuenta las compras propias antes de paginar y `totalPages` es `0` si no hay compras

#### Scenario: Client requests another user's purchase
- **WHEN** un Cliente consulta `GET /api/v1/purchases/{purchaseId}` con el ID de una compra ajena o inexistente
- **THEN** el sistema responde `404` con el código `PURCHASE_NOT_FOUND` y el mensaje `Compra no encontrada.`
- **AND** incluye el `correlationId` correspondiente a la solicitud
- **AND** usa la misma respuesta para ambos casos y no revela si la compra existe

#### Scenario: Client retrieves purchase details and tickets
- **WHEN** un Cliente consulta `GET /api/v1/purchases/{purchaseId}` para una compra propia
- **THEN** recibe `200` con `purchaseId`, `purchasedAt`, `totalPaid` y `tickets`
- **AND** cada ticket incluye `ticketId`, la instantánea del nombre y fecha del evento, ubicación, `zoneId` y `pricePaid`
- **AND** incluye `seatNumber` solo para tickets de asiento numerado y usa las instantáneas históricas, no la configuración actual del evento

#### Scenario: Invalid purchase history pagination
- **WHEN** un Cliente consulta `GET /api/v1/purchases` sin `page` o `size`, o con valores que no sean enteros positivos
- **THEN** el sistema responde `400` con el código `INVALID_REQUEST`

#### Scenario: Purchase history or details without valid authentication
- **WHEN** una persona consulta el historial o detalle sin JWT o con un JWT inválido
- **THEN** el sistema responde `401` con el código `UNAUTHORIZED`

#### Scenario: Non-client requests purchase history or details
- **WHEN** una persona autenticada sin rol `CLIENTE` consulta el historial o detalle de compras
- **THEN** el sistema responde `403` con el código `FORBIDDEN`
