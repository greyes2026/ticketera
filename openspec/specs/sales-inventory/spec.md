# sales-inventory Specification

## Purpose

Define la inicialización operativa del inventario y la compra íntegra e idempotente de tickets numerados y no numerados.

## Requirements

### Requirement: Inicialización operativa e idempotencia del inventario

Entradas/Ventas SHALL inicializar y actualizar la configuración operativa del inventario de un evento respetando la identidad contractual (`eventId` + `configurationVersion`), el registro de intentos (`attemptId`) y la recuperación de resultados históricos.

Cuando la inicialización corresponda a una nueva versión válida sin ventas que lo impidan, el sistema SHALL sustituir íntegramente la versión operativa anterior en forma atómica. Si la inicialización es rechazada o falla, SHALL conservar intacta la versión operativa anterior.

#### Scenario: Sustitución íntegra de la versión operativa válida
- **WHEN** se recibe una inicialización válida para `eventId` + `configurationVersion` sin ventas existentes que impidan el cambio
- **THEN** sustituye íntegramente la versión operativa anterior del inventario y registra el resultado asociado al `attemptId`

#### Scenario: Preservación de la versión anterior ante rechazo o fallo
- **WHEN** la inicialización es rechazada o falla en su validación o procesamiento
- **THEN** conserva intacta la versión operativa anterior del inventario y registra el resultado correspondiente al `attemptId`

#### Scenario: Recuperación de resultado ante reentrega del mismo intento
- **WHEN** se reenvía un comando con un `attemptId` previamente procesado
- **THEN** recupera el resultado registrado para ese intento, sin repetir la mutación del inventario ni alterar el resultado histórico

#### Scenario: Recuperación de resultado de una versión ya inicializada
- **WHEN** se recibe un nuevo intento para una combinación `eventId` + `configurationVersion` cuya inicialización ya finalizó exitosamente
- **THEN** devuelve el resultado histórico de la inicialización sin repetir la mutación del inventario

### Requirement: Activación de ventas e idempotencia

Entradas/Ventas SHALL procesar el comando `event.published` para habilitar las ventas de la combinación `eventId` + `configurationVersion` indicada y SHALL publicar un resultado correlacionado mediante su Outbox. El comando SHALL incluir `activationAttemptId`, `correlationId` y `activationRetryNumber`.

La habilitación de ventas y la persistencia del resultado en Outbox SHALL realizarse dentro de una misma transacción. La activación SHALL ser idempotente por `eventId` + `configurationVersion`; la repetición de una activación ya completada SHALL producir un resultado `SUCCESS` sin repetir efectos.

#### Scenario: Activación exitosa
- **WHEN** se recibe `event.published` para una versión operativa existente, vigente y con inventario habilitable
- **THEN** habilita las ventas (`salesEnabled: true`)
- **AND** persiste en Outbox un resultado `SUCCESS` correlacionado con `eventId`, `configurationVersion` y `activationAttemptId`

#### Scenario: Activación ya realizada
- **WHEN** se recibe nuevamente un comando para una combinación `eventId` + `configurationVersion` cuyas ventas ya están habilitadas
- **THEN** no repite la mutación
- **AND** persiste en Outbox un resultado `SUCCESS` para el `activationAttemptId` recibido

#### Scenario: Inventario inexistente
- **WHEN** se recibe un comando de activación y no existe inventario para el evento y versión solicitados
- **THEN** no habilita ventas
- **AND** persiste en Outbox un resultado `REJECTED` con motivo `INVENTORY_NOT_FOUND`

#### Scenario: Versión de configuración no operativa
- **WHEN** se recibe un comando de activación cuya `configurationVersion` no coincide con la versión operativa vigente y no existe una versión posterior vigente que la haya reemplazado
- **THEN** no modifica el inventario ni habilita ventas
- **AND** persiste en Outbox un resultado `REJECTED` con motivo `CONFIGURATION_VERSION_MISMATCH`

#### Scenario: Versión solicitada obsoleta
- **WHEN** se recibe un comando de activación para una `configurationVersion` reemplazada por una versión posterior vigente
- **THEN** no modifica el inventario ni habilita ventas
- **AND** persiste en Outbox un resultado `REJECTED` con motivo `OBSOLETE_VERSION`

#### Scenario: Inventario cerrado
- **WHEN** se recibe un comando de activación para un inventario que no puede habilitar ventas por encontrarse cerrado
- **THEN** no habilita ventas
- **AND** persiste en Outbox un resultado `REJECTED` con motivo `INVENTORY_CLOSED`

#### Scenario: Confirmación del consumo después de persistir el resultado
- **WHEN** Ventas procesa un comando de activación cuyo resultado es `SUCCESS` o `REJECTED`
- **THEN** confirma la transacción local que persiste el resultado en Outbox y, cuando corresponde, habilita las ventas
- **AND** solo después del commit confirma normalmente el mensaje de RabbitMQ
- **AND** un resultado `REJECTED` de negocio no provoca reentregas automáticas del comando

#### Scenario: Atomicidad de la activación y su resultado
- **WHEN** se procesa una activación que puede habilitar ventas
- **THEN** la modificación de `salesEnabled` y la creación del resultado en Outbox se confirman en la misma transacción
- **AND** si la transacción falla, ninguna de las dos operaciones queda confirmada

#### Scenario: Error técnico durante la activación
- **WHEN** ocurre un error técnico transitorio que impide completar el procesamiento del comando o persistir su resultado
- **THEN** propaga la excepción y no confirma el mensaje de RabbitMQ
- **AND** permite que el mecanismo de reentrega/reintento de RabbitMQ vuelva a procesarlo
- **AND** no genera un resultado `REJECTED` para representar el fallo técnico

#### Scenario: Publicación del resultado de activación
- **WHEN** existe un resultado de activación pendiente en Outbox
- **THEN** lo publica hacia el exchange contractual con routing key `sales.activation.result`
- **AND** marca el registro como publicado únicamente después de confirmar la publicación y verificar que el mensaje no fue devuelto

#### Scenario: Correlación del resultado de activación
- **WHEN** Entradas/Ventas genera un resultado de activación
- **THEN** incluye `eventId`, `configurationVersion`, `activationAttemptId`, `correlationId` y `activationRetryNumber` recibidos en el comando
- **AND** informa el estado `SUCCESS` o `REJECTED` y, para los rechazos, su motivo y mensaje

### Requirement: Consulta pública de disponibilidad

La disponibilidad SHALL reflejar asientos y cupos disponibles de la versión operativa sin requerir JWT.

#### Scenario: Inventario disponible
- **WHEN** existe una versión operativa y el evento todavía no comenzó
- **THEN** devuelve versión, asientos y zonas disponibles

#### Scenario: Evento iniciado
- **WHEN** existe inventario operativo y `now` es igual o posterior a `startsAt`
- **THEN** responde `409 EVENT_ALREADY_STARTED`

### Requirement: Verificación interna de existencia del evento

Cuando Entradas/Ventas necesite verificar la existencia de un evento y no disponga de una versión operativa local del inventario, SHALL consultar el endpoint interno de existencia de `ms-eventos` mediante una única llamada HTTP por solicitud del cliente, sin reintentos automáticos.

- El timeout de la llamada SHALL ser configurable, con un valor inicial de `2s`, independiente del timeout utilizado para la despublicación.
- Ante un timeout, error de red o conexión, respuesta HTTP `401` o `403` por rechazo de `X-Service-Token`, respuesta HTTP `5xx` o payload malformado o inesperado, Entradas/Ventas SHALL responder `503 SERVICE_UNAVAILABLE`.
- Estos fallos SHALL NOT interpretarse como confirmación de inexistencia ni producir `404` o `409`.
- Una nueva solicitud del cliente SHALL poder iniciar una nueva verificación.

#### Scenario: Fallo técnico durante la verificación de existencia
- **WHEN** la llamada interna presenta cualquiera de los fallos técnicos definidos en este requisito
- **THEN** Entradas/Ventas responde `503 SERVICE_UNAVAILABLE`
- **AND** no afirma que el evento sea inexistente
- **AND** no ejecuta reintentos automáticos.

#### Scenario: Nueva solicitud después de un fallo de verificación
- **WHEN** una nueva solicitud del cliente requiere verificar la existencia del mismo evento después de un fallo anterior
- **THEN** Entradas/Ventas puede realizar una nueva llamada HTTP interna.

### Requirement: Compra íntegra

El sistema SHALL aceptar una compra solo con ventas abiertas, versión vigente y todos los ítems disponibles.

#### Scenario: Compra exitosa
- **WHEN** las ventas están habilitadas y la selección completa está disponible
- **THEN** descuenta inventario, crea la compra y emite tickets con instantáneas de datos y precios

#### Scenario: Selección parcialmente disponible
- **WHEN** uno o más asientos o cantidades no están disponibles
- **THEN** rechaza la compra completa con `409 INVENTORY_UNAVAILABLE` e identifica los conflictos

#### Scenario: Pago rechazado
- **WHEN** el simulador rechaza el pago deterministamente
- **THEN** responde `422 PAYMENT_REJECTED` sin crear compra ni modificar inventario

### Requirement: Idempotencia de compras

El sistema SHALL asociar de forma persistente Cliente, clave de idempotencia, contenido y resultado.

#### Scenario: Repetición con mismo contenido
- **WHEN** se repite una compra con la misma clave y contenido
- **THEN** devuelve el resultado original sin duplicar compra, inventario ni tickets

#### Scenario: Repetición con contenido distinto
- **WHEN** se reutiliza la clave con otro contenido
- **THEN** responde `409 IDEMPOTENCY_KEY_REUSED` sin evaluar nuevamente la operación

### Requirement: Consulta interna acotada de eventos adquiridos
Ventas SHALL exponer `GET /api/v1/internal/clients/{clientId}/purchased-events` para devolver hasta `maxEvents` identificadores únicos de eventos comprados por el cliente, sin exponer compras completas, importes, tickets, asientos ni zonas.

#### Scenario: Historial con compras
- **WHEN** se consulta el historial de un cliente con compras
- **THEN** responde `200 OK` con `{"eventIds":[...]}` en orden de compra más reciente primero y hasta `maxEvents` identificadores únicos

#### Scenario: Historial sin compras
- **WHEN** se consulta el historial de un cliente sin compras
- **THEN** responde `200 OK` con `{"eventIds":[]}`

#### Scenario: Un evento aparece en compras distintas
- **WHEN** varias compras del cliente contienen el mismo `eventId`
- **THEN** el endpoint devuelve ese identificador una sola vez, conservando la aparición más reciente

#### Scenario: Compras con igual fecha
- **WHEN** dos o más compras tienen el mismo `purchasedAt`
- **THEN** el endpoint no establece un orden contractual secundario entre ellas

#### Scenario: Páginas con identificadores repetidos
- **WHEN** una página de compras no contiene suficientes `eventId` distintos para alcanzar `maxEvents`
- **THEN** el endpoint continúa recorriendo compras paginadas hasta alcanzar el límite o agotar el historial

#### Scenario: Consulta sin cargar datos innecesarios
- **WHEN** el endpoint lee el historial para formar la respuesta
- **THEN** obtiene únicamente los datos necesarios para ordenar y devolver `eventId`, sin cargar las entidades completas de compra ni su colección de tickets

### Requirement: Validación del límite de historial
El parámetro opcional `maxEvents` SHALL tener valor predeterminado `5` y aceptar únicamente valores entre `1` y `20`, inclusive.

#### Scenario: Límite predeterminado
- **WHEN** la solicitud omite `maxEvents`
- **THEN** el endpoint devuelve como máximo `5` identificadores únicos

#### Scenario: Límite válido explícito
- **WHEN** la solicitud especifica `maxEvents` entre `1` y `20`
- **THEN** el endpoint usa ese límite para la cantidad máxima de identificadores únicos

#### Scenario: Límite inválido
- **WHEN** `maxEvents` vale `0`, es negativo o supera `20`
- **THEN** el endpoint responde `400 Bad Request` sin corregir ni limitar silenciosamente el valor

### Requirement: Autorización exclusiva por token de servicio
La ruta de historial SHALL estar excluida del filtro JWT de autenticación de usuarios y autorizarse exclusivamente mediante `X-Service-Token`, sin aceptar JWT de usuario como sustituto; esta autorización SHALL limitarse a la ruta nueva y no alterar las reglas de seguridad existentes.

#### Scenario: Token de servicio válido
- **WHEN** la solicitud presenta un `X-Service-Token` válido
- **THEN** el endpoint puede procesar la consulta sin pasar por el filtro JWT de autenticación de usuarios ni requerir JWT de usuario

#### Scenario: Token ausente o inválido
- **WHEN** falta `X-Service-Token` o su valor no es válido
- **THEN** el endpoint responde `401 Unauthorized`

#### Scenario: JWT sin token de servicio
- **WHEN** la solicitud presenta un JWT de usuario válido, pero no presenta un `X-Service-Token` válido
- **THEN** el endpoint responde `401 Unauthorized`

#### Scenario: Validación y tratamiento del secreto
- **WHEN** se compara o registra información de autenticación de la ruta
- **THEN** la comparación del token se realiza en tiempo constante o equivalente y su valor no se registra en logs

#### Scenario: Protección de rutas existentes
- **WHEN** se añade autorización para la ruta de historial
- **THEN** se preserva el alcance actual de JWT, el comportamiento de `POST /api/v1/purchases`, el cierre de ventas y la denegación por defecto de las demás rutas

### Requirement: Error interno del historial
Ventas SHALL reportar los errores internos inesperados del endpoint de historial como `500 Internal Server Error`.

#### Scenario: Error inesperado al consultar el historial
- **WHEN** ocurre un error interno inesperado al procesar la solicitud
- **THEN** el endpoint responde `500 Internal Server Error`
