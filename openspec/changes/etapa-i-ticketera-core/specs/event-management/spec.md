# Spec Delta

## Purpose

Define cómo Event Owners crean y administran sus eventos, cómo el público descubre eventos disponibles y cómo la publicación refleja la preparación confirmada del inventario.

## ADDED Requirements

### Requirement: Event Owner manages owned events
El sistema MUST permitir que un Event Owner cree y gestione eventos propios, mientras que un Administrador puede consultar e intervenir sobre cualquier evento. Un Event Owner MUST NOT modificar eventos de otro propietario.

#### Scenario: Event Owner creates a draft
- **WHEN** un Event Owner crea un evento con datos descriptivos y oferta válidos
- **THEN** el sistema crea el evento en estado `BORRADOR` y lo asocia al usuario autenticado

#### Scenario: Event Owner accesses another owner's event
- **WHEN** un Event Owner intenta consultar o modificar un evento que pertenece a otro usuario
- **THEN** el sistema rechaza la operación sin revelar ni alterar el recurso ajeno

#### Scenario: Administrator manages events globally
- **WHEN** un Administrador consulta o interviene sobre un evento de cualquier propietario
- **THEN** el sistema permite la operación dentro de las reglas de ciclo de vida del evento

#### Scenario: Event Owner and Administrator inspect saved offers
- **WHEN** un Event Owner consulta su borrador o un Administrador consulta cualquier borrador o evento con publicación fallida
- **THEN** el sistema muestra la oferta guardada para editarla si está en `BORRADOR` o revisar/reintentar su publicación si está en `ERROR_PUBLICACION`

### Requirement: Event information supports varied events
El sistema MUST representar tipo, categoría principal, participantes y ubicación por separado. Las categorías proceden de un catálogo controlado; los participantes son reutilizables y no se duplican por diferencias triviales de nombre. Los eventos del MVP ocurren en Argentina y sus horarios se expresan en hora local.

#### Scenario: Event has distinct type and controlled category
- **WHEN** un Event Owner crea un evento
- **THEN** selecciona un tipo y una categoría principal independientes del catálogo controlado y puede asociar participantes reutilizables

#### Scenario: Participant is reused
- **WHEN** un Event Owner agrega un participante cuyo nombre ya existe tras normalizar mayúsculas y espacios
- **THEN** Eventos reutiliza el participante existente en lugar de crear un duplicado

#### Scenario: Event uses Argentina local time
- **WHEN** un Event Owner crea un evento del MVP
- **THEN** indica una ubicación en Argentina y fecha/hora interpretadas como hora local de esa ubicación

### Requirement: Public event discovery
El sistema MUST permitir navegar eventos publicados sin autenticación, paginar y ordenar el listado por fecha y hora de inicio ascendente. Los eventos que ya comenzaron MUST dejar de aparecer como disponibles para venta. Los datos de resumen MUST incluir identidad, tipo/categoría, fecha/hora, ubicación y participantes.

#### Scenario: Public or client lists upcoming events
- **WHEN** una persona anónima o un Cliente solicita una página del listado
- **THEN** recibe solo eventos publicados cuyo inicio aún no llegó, ordenados ascendentemente, con datos de resumen y controles de paginación

#### Scenario: Event Owner lists own drafts and errors
- **WHEN** un Event Owner autenticado consulta el listado de eventos
- **THEN** además de los eventos públicos recibe sus propios borradores y eventos con errores de publicación, pero no los borradores ni errores de otros propietarios

#### Scenario: Administrator lists all events
- **WHEN** un Administrador autenticado consulta el listado de eventos
- **THEN** puede consultar todos los eventos y sus estados, incluidos borradores y errores de publicación

#### Scenario: Event Owner consults own past events
- **WHEN** un Event Owner autenticado consulta uno de sus eventos cuya fecha y hora de inicio ya pasaron
- **THEN** puede seguir consultando sus datos y estado aunque el evento ya no aparezca en el listado público de venta

#### Scenario: Public event details
- **WHEN** una persona consulta el detalle de un evento publicado y futuro
- **THEN** recibe sus datos descriptivos sin necesitar una cuenta

### Requirement: Publication waits for inventory readiness
El sistema MUST tratar la publicación como pendiente hasta que Entradas/Ventas confirme la creación del inventario para la versión de configuración solicitada. El evento MUST NOT ser visible públicamente antes de esa confirmación.

#### Scenario: Inventory provisioning succeeds
- **WHEN** Entradas/Ventas confirma el inventario de una versión de configuración pendiente
- **THEN** Eventos marca esa versión como `PUBLICADO` y permite su descubrimiento público

#### Scenario: Inventory provisioning fails
- **WHEN** Entradas/Ventas informa un fallo permanente de configuración
- **THEN** Eventos mantiene el evento no publicado y expone `ERROR_PUBLICACION` al propietario y al Administrador

#### Scenario: Duplicate publish request for pending or published version
- **WHEN** se repite una solicitud de publicación para una versión ya pendiente o publicada
- **THEN** Eventos devuelve el resultado existente sin incrementar la versión ni crear otra publicación

### Requirement: Failed publication can be retried or corrected
El sistema MUST distinguir errores transitorios de errores permanentes y un reintento de la misma versión de una corrección que crea una versión nueva de configuración. Los errores transitorios MUST tener hasta tres reintentos automáticos con espera creciente; un error permanente no se reintenta automáticamente.

#### Scenario: Transient publication error is retried
- **WHEN** un intento de publicación falla por una causa transitoria
- **THEN** el sistema reintenta automáticamente con espera creciente hasta tres veces, conservando el evento, versión e ID del intento durante las reentregas

#### Scenario: Permanent publication error is not retried automatically
- **WHEN** Entradas/Ventas informa un error permanente de validación o configuración
- **THEN** el sistema no aplica reintentos automáticos y expone el error para corrección

#### Scenario: Automatic retries are exhausted
- **WHEN** un error transitorio sigue ocurriendo después de los tres reintentos automáticos
- **THEN** el comando se deriva a la DLQ y el evento pasa a `ERROR_PUBLICACION`

#### Scenario: Retry failed version
- **WHEN** el propietario del evento o un Administrador solicita reintentar una publicación fallida sin cambiar la configuración
- **THEN** Eventos inicia un nuevo intento con ID de intento nuevo y la misma versión de configuración

#### Scenario: Duplicate manual retry while pending
- **WHEN** se repite una solicitud de reintento mientras ya hay un intento pendiente para esa versión
- **THEN** Eventos devuelve el intento pendiente existente y no crea otro comando en la outbox

#### Scenario: Correct and republish
- **WHEN** el propietario o un Administrador devuelve un evento fallido a `BORRADOR`, corrige su oferta y vuelve a publicar
- **THEN** Eventos publica una nueva versión de configuración y no reutiliza la identidad de la versión anterior

### Requirement: Event offer changes are restricted after sales
El sistema MUST permitir editar la oferta solo en `BORRADOR`. Un evento publicado sin ventas puede volver a `BORRADOR` solo tras confirmar el cierre efectivo de ventas en Entradas/Ventas; después de la primera venta, el evento no puede despublicarse y solo su descripción puede modificarse.

#### Scenario: Unpublish event without sales
- **WHEN** el propietario o un Administrador solicita despublicar un evento sin ventas
- **THEN** Eventos solo lo oculta del listado público y lo devuelve a `BORRADOR` después de recibir de Entradas/Ventas la confirmación del cierre efectivo de ventas
- **AND** si el cierre no se confirma o su resultado es incierto por timeout, Eventos conserva el evento como `PUBLICADO`

#### Scenario: Reject unpublish after a sale
- **WHEN** alguien intenta despublicar un evento con al menos una venta
- **THEN** el sistema rechaza la operación y el evento permanece publicado

#### Scenario: Concurrent purchase wins over unpublish
- **WHEN** una compra se confirma antes de que Entradas/Ventas pueda cerrar las ventas para despublicar esa versión
- **THEN** Entradas/Ventas rechaza el cierre y Eventos conserva el evento publicado

#### Scenario: Unpublish wins over concurrent purchase
- **WHEN** Entradas/Ventas cierra las ventas de una versión sin ventas antes de que se confirme una compra concurrente
- **THEN** rechaza la compra y Eventos devuelve el evento a `BORRADOR` tras confirmar el cierre

#### Scenario: Unpublish close request times out
- **WHEN** Eventos no recibe respuesta a tiempo al solicitar el cierre de ventas
- **THEN** considera incierto el resultado y no interpreta automáticamente el timeout como un rechazo del cierre ni confirma la transición a `BORRADOR`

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
