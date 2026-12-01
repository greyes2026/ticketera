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
El sistema SHALL iniciar publicaciones versionadas y correlacionar cada resultado con evento, versión, intento y reintento.

#### Scenario: Primera publicación
- **WHEN** un propietario inicia la publicación de un borrador
- **THEN** incrementa la versión, registra el comando y responde `202 PENDIENTE_PUBLICACION`

#### Scenario: Resultado tardío válido
- **WHEN** llega un `SUCCESS` vigente después de timeout o agotamiento
- **THEN** acepta el éxito sin repetir efectos

### Requirement: Despublicación con cierre de ventas
El sistema SHALL despublicar un evento publicado solo después de confirmar el cierre efectivo de ventas.

#### Scenario: Cierre confirmado
- **WHEN** Entradas/Ventas confirma `CLOSED` y se persiste la transición local
- **THEN** responde `200` con estado `BORRADOR`

#### Scenario: Evento con ventas
- **WHEN** Entradas/Ventas informa ventas existentes
- **THEN** conserva el evento `PUBLICADO` y responde `409 EVENT_HAS_SALES`

#### Scenario: Garantía de publicación y enrutamiento
- **WHEN** se publica un mensaje hacia RabbitMQ utilizando publisher confirms y la marca `mandatory`
- **THEN** se verifica la aceptación del mensaje por el broker y se gestionan los mensajes devueltos cuando el mensaje no puede enrutarse a ninguna cola.

### Requirement: Actualización parcial de la descripción del evento

El sistema SHALL permitir que el propietario del evento o un Administrador actualice exclusivamente su descripción mediante `PATCH /api/v1/events/{eventId}/description`, incluso después de realizada la primera venta.

La operación SHALL modificar únicamente el atributo `description`, sin alterar el estado de publicación del evento ni su oferta, zonas o precios asociados.

#### Scenario: Actualización de descripción por el propietario o un Administrador

- **WHEN** el propietario del evento o un Administrador solicita actualizar su descripción
- **THEN** actualiza únicamente el atributo `description` y responde `200` con el identificador del evento y su estado actual

#### Scenario: Actualización de descripción después de la primera venta

- **WHEN** el propietario del evento o un Administrador actualiza la descripción de un evento que ya tiene ventas
- **THEN** permite la actualización sin modificar el estado de publicación ni la oferta del evento
