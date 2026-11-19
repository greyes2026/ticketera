# Spec Delta

## Purpose

Define cómo se configura y consulta el inventario de entradas, cómo se procesan compras concurrentes sin excederlo y cómo los clientes reciben y consultan sus tickets.

## ADDED Requirements

### Requirement: Inventory supports numbered seats and general zones
Entradas/Ventas MUST crear inventario para una versión de evento con asientos numerados individuales, zonas generales con cupo limitado, o ambas modalidades. Cada sector/zona MUST tener un precio en ARS.

#### Scenario: Provision mixed inventory
- **WHEN** Entradas/Ventas recibe una configuración válida de un evento con asientos numerados y zonas generales
- **THEN** crea el inventario de ambas modalidades asociado al evento y a la versión de configuración

#### Scenario: Duplicate inventory provisioning command
- **WHEN** Entradas/Ventas recibe nuevamente un comando de aprovisionamiento para el mismo evento y versión
- **THEN** devuelve el resultado existente sin duplicar asientos, zonas ni cupos

### Requirement: Public availability reflects current inventory
El sistema MUST permitir consultar precios y disponibilidad actual de eventos publicados que aún no comenzaron, sin autenticación, y MUST identificar la versión de configuración consultada.

#### Scenario: Availability for numbered and general admission
- **WHEN** una persona consulta la disponibilidad de un evento publicado y futuro
- **THEN** recibe los asientos numerados disponibles y el cupo disponible por zona, con precios ARS y versión de configuración

#### Scenario: Availability outside sale window
- **WHEN** se consulta la disponibilidad de un evento no publicado o cuya hora de inicio ya llegó
- **THEN** el sistema no ofrece inventario comprable

### Requirement: Purchase input and authority
El sistema MUST permitir que un Cliente autenticado solicite entradas para un único evento indicando IDs de asientos o IDs de zona con cantidades. Entradas/Ventas MUST validar selección, versión y precios desde su propio inventario, sin confiar en importes enviados por el cliente.

#### Scenario: Valid purchase selection
- **WHEN** un Cliente autenticado solicita asientos o cantidades de zonas de un único evento con la versión vigente
- **THEN** Entradas/Ventas calcula el total desde sus precios y procesa la solicitud

#### Scenario: Stale inventory version
- **WHEN** una solicitud de compra usa una versión de configuración anterior a la vigente
- **THEN** Entradas/Ventas rechaza toda la compra sin modificar inventario y permite al cliente volver a consultar disponibilidad

### Requirement: Purchases preserve inventory integrity
El sistema MUST confirmar una compra de forma atómica: si cualquier ítem no está disponible, falla cualquier validación o el pago se rechaza, no se vende ningún ítem ni se excede el cupo. Una compra exitosa MUST reducir disponibilidad una sola vez.

#### Scenario: Concurrent purchase of the same numbered seat
- **WHEN** dos solicitudes concurrentes intentan comprar el mismo asiento disponible
- **THEN** como máximo una compra se confirma y el asiento no se vende dos veces

#### Scenario: Concurrent purchase of the last general-admission places
- **WHEN** solicitudes concurrentes compiten por un cupo general cuyo total solicitado supera la disponibilidad restante
- **THEN** se confirman únicamente las compras completas que caben dentro del cupo, se rechazan completas las demás y nunca se excede la capacidad

#### Scenario: One item is unavailable in a multi-item purchase
- **WHEN** una solicitud contiene varios ítems y al menos uno dejó de estar disponible
- **THEN** se rechaza toda la compra, no se modifica parcialmente el inventario y se identifican los ítems en conflicto

### Requirement: Purchases and sale closure are coordinated
Entradas/Ventas MUST verificar en la transacción que las ventas estén abiertas para el evento y la versión, y coordinar esa verificación con el cierre efectivo de ventas. El cierre MUST comprobar y cambiar el estado atómicamente solo si todavía no existen ventas.

#### Scenario: Purchase and sale closure compete
- **WHEN** una compra y el cierre de ventas de la misma versión se ejecutan concurrentemente
- **THEN** si se confirma la compra se rechaza el cierre, y si se confirma el cierre se rechaza la compra sin modificar inventario

### Requirement: Purchase attempts are idempotent
El sistema MUST asociar cada `Idempotency-Key` al Cliente y a una huella de la solicitud, y MUST conservar el resultado final del intento, incluso cuando sea un rechazo por disponibilidad o pago.

#### Scenario: Retry with same key and payload
- **WHEN** el mismo Cliente repite una solicitud con la misma clave y el mismo contenido
- **THEN** el sistema devuelve el resultado previamente guardado sin vender nuevamente ni reevaluar silenciosamente el inventario

#### Scenario: Reuse key with different payload
- **WHEN** el mismo Cliente reutiliza una clave con contenido diferente
- **THEN** el sistema rechaza la solicitud por conflicto y no modifica el inventario

#### Scenario: Different clients use same key
- **WHEN** dos Clientes distintos presentan la misma cadena como clave de idempotencia
- **THEN** cada clave se trata dentro del ámbito de su propio Cliente y no expone el resultado del otro

### Requirement: Simulated payment does not sell inventory on rejection
El sistema MUST simular el pago en servidor, aprobarlo por defecto en funcionamiento normal y permitir un rechazo determinista solo en pruebas o desarrollo. Un rechazo MUST conservar el resultado idempotente sin crear una compra ni alterar inventario.

#### Scenario: Simulated payment approval
- **WHEN** el pago simulado aprueba una solicitud con inventario disponible
- **THEN** la compra se confirma y se emiten los tickets correspondientes

#### Scenario: Controlled simulated payment rejection
- **WHEN** el entorno de pruebas activa el rechazo controlado para una solicitud válida
- **THEN** el intento queda rechazado, no se crea una compra ni se altera inventario y un reintento con la misma clave devuelve el mismo rechazo

### Requirement: Clients can retrieve their own purchases and tickets
El sistema MUST emitir un ticket digital identificable por cada asiento vendido o unidad de zona y permitir a un Cliente consultar solo sus propias compras y tickets, incluidos los datos históricos de la compra.

#### Scenario: Successful purchase issues tickets
- **WHEN** se confirma una compra
- **THEN** el Cliente recibe el ID de compra, total calculado y los tickets emitidos con instantánea de nombre del evento, fecha, ubicación, asiento/zona y precio pagado

#### Scenario: Client lists purchase history
- **WHEN** un Cliente consulta su historial
- **THEN** recibe sus compras paginadas en orden descendente por fecha

#### Scenario: Client requests another user's purchase
- **WHEN** un Cliente consulta el ID de una compra que pertenece a otra persona
- **THEN** el sistema responde como si el recurso no existiera y no revela sus datos
