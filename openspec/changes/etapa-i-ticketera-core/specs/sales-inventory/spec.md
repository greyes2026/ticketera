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

### Requirement: Habilitación de compras por publicación efectiva

Entradas/Ventas SHALL recibir y procesar la notificación de publicación efectiva para habilitar compras únicamente para la configuración vigente del evento. La notificación se recibe en la cola `sales.event.published`, vinculada con la routing key `event.published` al exchange directo `ticketera.publication`, y contiene `eventId` y `configurationVersion`. La habilitación no modifica las zonas, los asientos ni las cantidades disponibles del inventario.

#### Scenario: Recepción de la notificación de publicación efectiva

- **WHEN** Eventos publica una notificación con `eventId` y `configurationVersion` en `ticketera.publication` con routing key `event.published`
- **THEN** Entradas/Ventas la recibe desde `sales.event.published` y procesa esos dos campos

#### Scenario: Habilitación de la versión vigente

- **WHEN** la notificación corresponde a una configuración existente y vigente del evento, y el procesamiento finaliza correctamente
- **THEN** habilita las compras para ese `eventId` y `configurationVersion`
- **AND** no modifica las zonas, los asientos ni las cantidades disponibles del inventario

#### Scenario: Compra antes del procesamiento exitoso

- **WHEN** se solicita una compra para una configuración cuyas ventas aún no fueron habilitadas por el procesamiento exitoso de `event.published`
- **THEN** responde `409 SALE_NOT_OPEN`
- **AND** no modifica el inventario

#### Scenario: Notificación duplicada

- **WHEN** se procesa nuevamente una notificación que ya fue procesada correctamente para la misma versión
- **THEN** la notificación se reconoce exitosamente como procesada
- **AND** mantiene la habilitación sin duplicar efectos
- **AND** no modifica las configuraciones ni ningún dato del inventario

#### Scenario: Notificación de una versión anterior

- **WHEN** se recibe una notificación cuya `configurationVersion` es inferior a la versión vigente del evento
- **THEN** se reconoce exitosamente como procesada porque no requiere modificaciones
- **AND** no habilita ninguna configuración
- **AND** no modifica `salesEnabled` ni ningún otro dato del inventario
- **AND** no provoca una reentrega indefinida del mensaje

#### Scenario: Error técnico durante el procesamiento de la notificación

- **WHEN** un error técnico impide procesar una notificación `event.published`
- **THEN** la notificación no se reconoce como procesada exitosamente
- **AND** se permite que opere la política de reintentos configurada

#### Scenario: Notificación recibida después del cierre

- **WHEN** se recibe una notificación para una configuración cuyas ventas ya fueron cerradas
- **THEN** conserva el cierre y no vuelve a habilitar las ventas

#### Scenario: Habilitación obtiene el bloqueo antes que el cierre

- **WHEN** la operación de habilitación obtiene primero el bloqueo de fila de la configuración vigente
- **THEN** puede habilitar las ventas para esa versión mientras mantiene el bloqueo
- **AND** posteriormente el cierre obtiene el mismo bloqueo y cierra las ventas
- **AND** las ventas quedan cerradas y ninguna notificación las reabre

#### Scenario: Cierre obtiene el bloqueo antes que la habilitación

- **WHEN** el cierre obtiene primero el bloqueo de fila y cierra las ventas
- **THEN** la operación de habilitación posterior obtiene el mismo bloqueo y detecta `closed = true`
- **AND** conserva el cierre sin modificar `salesEnabled`
- **AND** ninguna notificación reabre las ventas

#### Scenario: Coherencia entre versión, habilitación y cierre

- **WHEN** una compra se procesa después de una notificación de publicación efectiva
- **THEN** solo se acepta si la versión solicitada es la vigente, las ventas están habilitadas para esa versión y no están cerradas
- **AND** si la versión solicitada no coincide con la vigente, responde `409 CONFIGURATION_VERSION_MISMATCH` sin modificar el inventario
- **AND** si las ventas no están habilitadas o ya están cerradas, responde `409 SALE_NOT_OPEN` sin modificar el inventario