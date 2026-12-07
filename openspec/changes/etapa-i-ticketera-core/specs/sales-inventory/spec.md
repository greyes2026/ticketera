# Spec Delta

## Purpose

Define la inicialización operativa del inventario y la compra íntegra e idempotente de tickets numerados y no numerados.

## ADDED Requirements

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