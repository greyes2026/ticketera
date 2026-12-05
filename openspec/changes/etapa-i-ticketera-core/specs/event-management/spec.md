# Spec Delta

## Purpose

Define la gestión y publicación de eventos por Event Owners y Administradores dentro del MVP.

## ADDED Requirements

### Requirement: Creación y edición de borradores
El sistema SHALL permitir crear o editar borradores completos según las validaciones de datos y oferta acordadas.

#### Scenario: Creación exitosa
- **WHEN** un Event Owner autenticado envía datos válidos
- **THEN** crea el borrador y responde `201` con identificador y estado

#### Scenario: Usuario sin permiso
- **WHEN** un usuario autenticado no posee el rol `EVENT_OWNER`
- **THEN** responde `403 FORBIDDEN`

#### Scenario: Edición fuera de borrador
- **WHEN** se intenta editar un evento que no está en `BORRADOR`
- **THEN** rechaza la operación sin modificar el evento

### Requirement: Visibilidad y consulta
El sistema SHALL aplicar visibilidad según rol y estado al listar y consultar eventos.

#### Scenario: Consulta pública
- **WHEN** una persona anónima o Cliente consulta un evento `PUBLICADO` cuyo inicio todavía no llegó
- **THEN** recibe el detalle público

#### Scenario: Consulta de propietario o administrador
- **WHEN** el propietario consulta su evento o un administrador consulta cualquier evento
- **THEN** recibe los datos permitidos para ese rol

### Requirement: Publicación asíncrona

El sistema SHALL iniciar publicaciones versionadas y correlacionar cada resultado con evento, versión, intento y reintento. SHALL distinguir resultados exitosos, rechazos permanentes y errores transitorios, y gestionar los reintentos automáticos y manuales según el contrato de publicación.

#### Scenario: Primera publicación

- **WHEN** un propietario inicia la publicación de un borrador
- **THEN** incrementa la versión, registra el comando y responde `202 PENDIENTE_PUBLICACION`

#### Scenario: Publicación exitosa

- **WHEN** recibe `SUCCESS` para la versión y el intento vigentes
- **THEN** cambia el estado del evento a `PUBLICADO` y registra la notificación `event.published` en su outbox

#### Scenario: Rechazo permanente

- **WHEN** recibe `REJECTED` de Entradas/Ventas
- **THEN** registra el rechazo y no inicia reintentos automáticos

#### Scenario: Error transitorio

- **WHEN** recibe `TECHNICAL_ERROR` de Entradas/Ventas
- **THEN** inicia un reintento automático si queda presupuesto, conservando el `attemptId` y avanzando el `retryNumber`

#### Scenario: Timeout de inicialización

- **WHEN** vence el timeout después de confirmar el envío y verificar su enrutamiento, sin recibir respuesta
- **THEN** considera el resultado transitorio e inicia el siguiente reintento si queda presupuesto
- **AND** no interpreta el timeout como prueba de que Entradas/Ventas no procesó el comando

#### Scenario: Agotamiento de reintentos automáticos

- **WHEN** se agotan los tres reintentos automáticos por errores transitorios o timeout
- **THEN** registra el estado `ERROR_PUBLICACION` y conserva el último comando para su envío a la DLQ
- **AND** no reprocesa automáticamente los comandos almacenados en la DLQ

#### Scenario: Resultado tardío válido

- **WHEN** llega un `SUCCESS` de la versión y el `attemptId` vigentes después de un timeout o del agotamiento de reintentos
- **THEN** acepta el éxito y actualiza el estado a `PUBLICADO` sin repetir efectos

#### Scenario: Resultado duplicado o desactualizado

- **WHEN** llega un resultado duplicado o correspondiente a otra versión o a un `attemptId` reemplazado
- **THEN** no repite efectos ni modifica el estado vigente

#### Scenario: Reintento manual permitido

- **WHEN** se agotaron los reintentos automáticos por errores transitorios o timeout
- **THEN** permite iniciar un nuevo intento conservando `eventId`, `configurationVersion` y `correlationId`
- **AND** genera un nuevo `attemptId` e inicia con `retryNumber: 0`

#### Scenario: Reintento manual rechazado permanentemente

- **WHEN** el último resultado de inicialización fue `REJECTED`
- **THEN** no permite reintentar la misma versión
- **AND** requiere volver a `BORRADOR`, corregir la configuración e iniciar una nueva publicación con una nueva versión

#### Scenario: Garantía de publicación y enrutamiento
- **WHEN** se publica un mensaje hacia RabbitMQ utilizando publisher confirms y la marca `mandatory`
- **THEN** se verifica la aceptación del mensaje por el broker y se gestionan los mensajes devueltos cuando el mensaje no puede enrutarse a ninguna cola.

### Requirement: Consulta del estado de publicación

El sistema SHALL permitir consultar el estado de publicación de un evento, incluyendo su versión de configuración y, cuando corresponda, el motivo del resultado.

#### Scenario: Consulta de borrador sin publicaciones anteriores

- **WHEN** se consulta un evento en `BORRADOR` que nunca inició una publicación
- **THEN** responde `200 OK` con estado `BORRADOR` y `configurationVersion: null`

#### Scenario: Consulta de publicación pendiente

- **WHEN** se consulta un evento cuya publicación fue iniciada y todavía no tiene un resultado definitivo
- **THEN** responde `200 OK` con la versión correspondiente y estado `PENDIENTE_PUBLICACION`

#### Scenario: Consulta de publicación exitosa

- **WHEN** se consulta un evento cuya publicación fue exitosa
- **THEN** responde `200 OK` con estado `PUBLICADO` y su versión correspondiente

#### Scenario: Consulta después del agotamiento de reintentos

- **WHEN** se consulta un evento que agotó los reintentos automáticos sin recibir respuesta de Entradas/Ventas debido a timeouts
- **THEN** responde `200 OK` con estado `ERROR_PUBLICACION` y motivo `PUBLICATION_UNCONFIRMED`
- **AND** no devuelve automáticamente el evento a `BORRADOR`

#### Scenario: Consulta después del agotamiento por error de procesamiento

- **WHEN** se consulta un evento que agotó los reintentos automáticos y cuyo último resultado fue `TECHNICAL_ERROR`
- **THEN** responde `200 OK` con estado `ERROR_PUBLICACION` y motivo `PROCESSING_ERROR`

#### Scenario: Consulta por propietario o Administrador

- **WHEN** el propietario del evento o un Administrador consulta su estado de publicación
- **THEN** recibe los datos permitidos del estado de publicación

#### Scenario: Consulta sin permisos

- **WHEN** un usuario sin permisos consulta el estado de publicación de un evento
- **THEN** recibe `404 EVENT_NOT_FOUND`, igual que para un evento inexistente

### Requirement: Despublicación con cierre de ventas
El sistema SHALL despublicar un evento publicado solo después de confirmar el cierre efectivo de ventas.

#### Scenario: Cierre confirmado
- **WHEN** Entradas/Ventas confirma `CLOSED` y se persiste la transición local
- **THEN** responde `200` con estado `BORRADOR`

#### Scenario: Evento con ventas
- **WHEN** Entradas/Ventas informa ventas existentes
- **THEN** conserva el evento `PUBLICADO` y responde `409 EVENT_HAS_SALES`

#### Scenario: Evento en BORRADOR
- **WHEN** el propietario o un Administrador solicita despublicar un evento que ya está en estado BORRADOR
- **THEN** el sistema responde 200 OK con el estado BORRADOR
- **AND** no solicita el cierre de ventas a Entradas/Ventas

#### Scenario: Evento en ERROR_PUBLICACION
- **WHEN** el propietario o un Administrador solicita despublicar un evento en estado ERROR_PUBLICACION
- **THEN** el sistema lo devuelve a BORRADOR y responde 200 OK
- **AND** no solicita el cierre de ventas a Entradas/Ventas
- **AND** los resultados tardíos de la publicación anterior no producen efectos

#### Scenario: Estado incompatible
- **WHEN** el propietario o un Administrador solicita despublicar un evento en estado PENDIENTE_PUBLICACION o FINALIZADO
- **THEN** el sistema responde 409 EVENT_STATE_CONFLICT
- **AND** conserva el estado del evento

#### Scenario: Cierre de ventas no confirmado
- **WHEN** Entradas/Ventas no confirma el cierre o el resultado es incierto por un timeout
- **THEN** el sistema responde 503 SALES_CLOSE_UNCONFIRMED
- **AND** conserva el evento en estado PUBLICADO

#### Scenario: Cierre confirmado pero persistencia local fallida
- **WHEN** Entradas/Ventas confirma el cierre de ventas
- **AND** Eventos no puede persistir localmente la transición a BORRADOR
- **THEN** el sistema responde 500 INTERNAL_ERROR
- **AND** conserva el evento en estado PUBLICADO

#### Scenario: Recuperación explícita tras cierre confirmado
- **GIVEN** Entradas/Ventas ya confirmó el cierre de ventas para la versión operativa del evento
- **AND** Eventos no pudo persistir la transición local a BORRADOR
- **WHEN** el propietario o un Administrador realiza una nueva solicitud explícita de despublicación
- **THEN** Eventos repite la solicitud de cierre de forma idempotente
- **AND** al recibir 200 CLOSED persiste el estado BORRADOR y responde 200 OK

#### Scenario: Versión operativa incompatible
- **WHEN** Entradas/Ventas responde 409 CONFIGURATION_VERSION_MISMATCH al solicitar el cierre de ventas
- **THEN** Eventos responde 409 EVENT_CONFIGURATION_CONFLICT
- **AND** conserva el evento en estado PUBLICADO

#### Scenario: Evento inexistente en Entradas/Ventas
- **WHEN** Entradas/Ventas responde 404 EVENT_NOT_FOUND al solicitar el cierre de ventas
- **THEN** Eventos responde 404 EVENT_SALES_NOT_FOUND
- **AND** conserva el evento en estado PUBLICADO

### Requirement: Actualización parcial de la descripción del evento

El sistema SHALL permitir que el propietario del evento o un Administrador actualice exclusivamente su descripción mediante `PATCH /api/v1/events/{eventId}/description`, incluso después de realizada la primera venta.

La operación SHALL modificar únicamente el atributo `description`, sin alterar el estado de publicación del evento ni su oferta, zonas o precios asociados.

#### Scenario: Actualización de descripción por el propietario o un Administrador

- **WHEN** el propietario del evento o un Administrador solicita actualizar su descripción
- **THEN** actualiza únicamente el atributo `description` y responde `200` con el identificador del evento y su estado actual

#### Scenario: Actualización de descripción después de la primera venta

- **WHEN** el propietario del evento o un Administrador actualiza la descripción de un evento que ya tiene ventas
- **THEN** permite la actualización sin modificar el estado de publicación ni la oferta del evento
