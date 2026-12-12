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

El sistema SHALL iniciar publicaciones versionadas y gestionar dos etapas correlacionadas: inicialización operativa del inventario y activación de ventas. SHALL distinguir los resultados de ambas etapas y correlacionar cada resultado con evento, versión y el identificador de intento correspondiente. SHALL gestionar los reintentos automáticos y manuales según el contrato de publicación.

#### Scenario: Primera publicación

- **WHEN** un propietario inicia la publicación de un borrador
- **THEN** incrementa la versión, registra el comando de inicialización y responde `202 PENDIENTE_PUBLICACION`

#### Scenario: Inicialización exitosa

- **WHEN** recibe `SUCCESS` de inicialización para la versión y el `attemptId` vigentes
- **THEN** registra el resultado exitoso de inicialización y encola `event.published` para iniciar la activación de ventas
- **AND** conserva el evento en `PENDIENTE_PUBLICACION`
- **AND** genera un nuevo `activationAttemptId` para el ciclo de activación
- **AND** incluye el `correlationId` vigente y `activationRetryNumber: 0` en el primer comando

#### Scenario: Publicación completada

- **WHEN** recibe `SUCCESS` de activación para el evento, versión y `activationAttemptId` vigentes
- **THEN** cambia el estado del evento a `PUBLICADO`

#### Scenario: Rechazo permanente de inicialización

- **WHEN** recibe `REJECTED` de inicialización de Entradas/Ventas
- **THEN** registra el rechazo y no inicia reintentos automáticos

#### Scenario: Error transitorio de inicialización

- **WHEN** recibe `TECHNICAL_ERROR` de inicialización de Entradas/Ventas
- **THEN** inicia un reintento automático si queda presupuesto, conservando el `attemptId` y avanzando el `retryNumber`

#### Scenario: Timeout de inicialización

- **WHEN** vence el timeout de inicialización después de confirmar el envío y verificar su enrutamiento, sin recibir respuesta
- **THEN** considera el resultado transitorio e inicia el siguiente reintento si queda presupuesto
- **AND** no interpreta el timeout como prueba de que Entradas/Ventas no procesó el comando

#### Scenario: Agotamiento de reintentos de inicialización

- **WHEN** se agotan los tres reintentos automáticos de inicialización por errores transitorios o timeout
- **THEN** registra el estado `ERROR_PUBLICACION` y conserva el último comando para su envío a la DLQ
- **AND** no reprocesa automáticamente los comandos almacenados en la DLQ

#### Scenario: Resultado tardío válido de inicialización

- **WHEN** llega un `SUCCESS` de inicialización correspondiente a la versión y al `attemptId` vigentes después de un timeout o del agotamiento de reintentos
- **THEN** registra la inicialización exitosa e inicia la activación de ventas si ese ciclo sigue vigente
- **AND** no marca todavía el evento como `PUBLICADO`

#### Scenario: Resultado duplicado o desactualizado de inicialización

- **WHEN** llega un resultado de inicialización duplicado o correspondiente a otra versión o a un `attemptId` reemplazado
- **THEN** no repite efectos ni modifica el estado vigente

#### Scenario: Timeout de activación

- **WHEN** vence el timeout de activación después de confirmar el envío y verificar su enrutamiento, sin recibir un resultado
- **THEN** reenvía `event.published` si queda presupuesto de reintentos automáticos
- **AND** conserva el mismo `activationAttemptId` e incrementa `activationRetryNumber` al persistir y encolar cada reenvío
- **AND** no interpreta el timeout como prueba de que Ventas no procesó el comando

#### Scenario: Agotamiento de reintentos de activación

- **WHEN** se agotan los tres reintentos automáticos de activación sin recibir un resultado
- **THEN** registra el estado global `ERROR_PUBLICACION` con motivo `PUBLICATION_UNCONFIRMED`
- **AND** conserva `activationStatus: PENDING` porque no recibió un resultado de Ventas
- **AND** no envía los comandos de activación a la DLQ

#### Scenario: Resultado tardío válido de activación

- **WHEN** llega `SUCCESS` de activación para el evento, versión y `activationAttemptId` vigentes después de un timeout o del agotamiento de reintentos
- **THEN** acepta el éxito y actualiza el estado global a `PUBLICADO` sin repetir efectos

#### Scenario: Rechazo permanente de activación

- **WHEN** llega `REJECTED` de activación para el ciclo vigente
- **THEN** registra `activationStatus: REJECTED`, junto con su motivo y mensaje
- **AND** cambia el estado global de publicación a `ERROR_PUBLICACION` y refleja la causa en `reason` y `message`
- **AND** no inicia reintentos automáticos de activación

#### Scenario: Resultado duplicado o desactualizado de activación

- **WHEN** llega un resultado de activación duplicado o correspondiente a otra versión o a un `activationAttemptId` reemplazado
- **THEN** no repite efectos ni modifica el estado vigente

#### Scenario: Reintento manual de inicialización

- **WHEN** la inicialización agotó sus reintentos automáticos por errores transitorios o timeout
- **THEN** permite iniciar un nuevo intento de inicialización conservando `eventId`, `configurationVersion` y `correlationId`
- **AND** genera un nuevo `attemptId` e inicia con `retryNumber: 0`

#### Scenario: Reintento manual de activación

- **WHEN** la inicialización finalizó exitosamente y la activación quedó en `ERROR_PUBLICACION` por agotamiento de reintentos automáticos sin recibir un resultado de negocio
- **THEN** permite iniciar un nuevo ciclo de activación sin repetir la inicialización
- **AND** conserva `eventId`, `configurationVersion` y `correlationId`
- **AND** genera un nuevo `activationAttemptId` e inicia con `activationRetryNumber: 0`
- **AND** restablece el estado global a `PENDIENTE_PUBLICACION` y limpia los motivos y mensajes del ciclo de activación anterior

#### Scenario: Reintento manual de activación rechazado

- **WHEN** la activación finalizó con un resultado `REJECTED` de negocio
- **THEN** no permite iniciar otro ciclo de activación para la misma versión
- **AND** requiere corregir la condición que produjo el rechazo e iniciar una nueva publicación con una nueva versión

#### Scenario: Reintento manual de activación cuando ya está publicada

- **WHEN** la activación finalizó exitosamente y el evento está `PUBLICADO`
- **THEN** no permite iniciar un nuevo ciclo de activación

#### Scenario: Reintento manual rechazado permanentemente en inicialización

- **WHEN** el último resultado de inicialización fue `REJECTED`
- **THEN** no permite reintentar la misma versión
- **AND** requiere volver a `BORRADOR`, corregir la configuración e iniciar una nueva publicación con una nueva versión

#### Scenario: Garantía de publicación y enrutamiento

- **WHEN** se publica un mensaje hacia RabbitMQ utilizando publisher confirms y la marca `mandatory`
- **THEN** se verifica la aceptación del mensaje por el broker y se gestionan los mensajes devueltos cuando el mensaje no puede enrutarse a ninguna cola

### Requirement: Consulta del estado de publicación

El sistema SHALL permitir consultar el estado general de publicación y, cuando corresponda, el estado específico de la etapa de activación, incluyendo la versión de configuración y los motivos y mensajes asociados.

- `status`, `reason` y `message` SHALL reflejar el estado general de la publicación.
- `activationStatus`, `activationReason` y `activationMessage` SHALL reflejar el resultado de la etapa de activación y podrán ser nulos o estar pendientes hasta que esa etapa comience.
- Cuando falle la activación y la publicación pase a `ERROR_PUBLICACION`, ambos niveles podrán expresar la misma causa: el nivel global representa el cierre de la publicación y el nivel de activación conserva el detalle de esa etapa.

#### Scenario: Consulta de borrador sin publicaciones anteriores

- **WHEN** se consulta un evento en `BORRADOR` que nunca inició una publicación
- **THEN** responde `200 OK` con estado `BORRADOR` y `configurationVersion: null`

#### Scenario: Consulta durante la inicialización

- **WHEN** se consulta un evento cuya inicialización fue iniciada y todavía no tiene un resultado definitivo
- **THEN** responde `200 OK` con la versión correspondiente y estado global `PENDIENTE_PUBLICACION`
- **AND** los campos de activación todavía no registran un resultado

#### Scenario: Consulta durante la activación

- **WHEN** se consulta un evento cuya inicialización finalizó exitosamente y cuya activación está en curso
- **THEN** responde `200 OK` con estado global `PENDIENTE_PUBLICACION` y `activationStatus: PENDING`

#### Scenario: Consulta de publicación exitosa

- **WHEN** se consulta un evento cuya activación finalizó exitosamente
- **THEN** responde `200 OK` con estado global `PUBLICADO` y su versión correspondiente
- **AND** informa `activationStatus: SUCCESS`

#### Scenario: Consulta después del agotamiento de reintentos de inicialización

- **WHEN** se consulta un evento cuya inicialización agotó los reintentos automáticos sin recibir respuesta debido a timeouts
- **THEN** responde `200 OK` con estado global `ERROR_PUBLICACION` y motivo `PUBLICATION_UNCONFIRMED`
- **AND** no devuelve automáticamente el evento a `BORRADOR`

#### Scenario: Consulta después del agotamiento de reintentos de activación

- **WHEN** se consulta un evento cuya activación agotó los reintentos automáticos sin recibir respuesta de Ventas
- **THEN** responde `200 OK` con estado global `ERROR_PUBLICACION` y motivo `PUBLICATION_UNCONFIRMED`
- **AND** mantiene `activationStatus: PENDING` porque no se recibió un resultado de Ventas
- **AND** informa `activationReason: PUBLICATION_UNCONFIRMED` y un `activationMessage` generado por Eventos para indicar que no recibió respuesta dentro del límite de reintentos

#### Scenario: Consulta después de un rechazo de activación

- **WHEN** se consulta un evento cuya activación fue rechazada
- **THEN** responde `200 OK` con estado global `ERROR_PUBLICACION`
- **AND** informa `activationStatus: REJECTED`, `activationReason` y `activationMessage`
- **AND** `reason` y `message` reflejan la causa del fallo global

#### Scenario: Consulta por propietario o Administrador

- **WHEN** el propietario del evento o un Administrador consulta su estado de publicación
- **THEN** recibe los datos permitidos del estado global y de la etapa de activación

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
