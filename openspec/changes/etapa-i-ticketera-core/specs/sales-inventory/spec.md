# Spec Delta

## Purpose

Define la inicialización operativa del inventario y la compra íntegra e idempotente de tickets numerados y no numerados.

## ADDED Requirements

### Requirement: Inicialización operativa del inventario
Entradas/Ventas SHALL aplicar una configuración íntegra y rechazar configuraciones inválidas sin exponer inventario parcial.

#### Scenario: Inicialización válida
- **WHEN** se recibe una configuración con zonas válidas y únicas
- **THEN** persiste el inventario operativo y devuelve el resultado exitoso acordado

#### Scenario: Configuración inválida
- **WHEN** existe una zona duplicada, asiento repetido o la lista de zonas está vacía
- **THEN** rechaza la inicialización con `INVALID_CONFIGURATION`

### Requirement: Consulta pública de disponibilidad
La disponibilidad SHALL reflejar asientos y cupos disponibles de la versión operativa sin requerir JWT.

#### Scenario: Inventario disponible
- **WHEN** existe una versión operativa y el evento todavía no comenzó
- **THEN** devuelve versión, asientos y zonas disponibles

#### Scenario: Evento iniciado
- **WHEN** existe inventario operativo y `now` es igual o posterior a `startsAt`
- **THEN** responde `409 EVENT_ALREADY_STARTED`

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
