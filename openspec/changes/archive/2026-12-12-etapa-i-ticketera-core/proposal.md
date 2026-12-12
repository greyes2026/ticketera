# Proposal

## Why

La Primera Entrega necesita una base especificada para implementar el core de una plataforma de ticketera: identidad y acceso, gestión de eventos, inventario y compras, publicación entre microservicios y bitácora administrativa.

Los contratos v2 cierran los flujos, mensajes, estados, permisos y respuestas HTTP entre servicios. Esta propuesta convierte ese marco en capacidades verificables sin incorporar funcionalidades de Etapas II o III.

## What Changes

- Definir las capacidades de registro, login, búsqueda de clientes y administración de roles.
- Definir la gestión de eventos, publicaciones, despublicaciones, visibilidad y consulta.
- Definir la inicialización de inventario, disponibilidad, cierre de ventas y compras de tickets.
- Definir la replicación y consulta centralizada de eventos de bitácora HTTP.
- Proveer mockups de los flujos principales, pruebas de unidad e integración, datos iniciales variados y un entorno reproducible para desarrollo y evaluación.
- Mantener fuera de alcance las devoluciones, colas masivas de venta, recomendaciones, búsqueda avanzada y cache.

## Capabilities

### New Capabilities

- `identity-access`: registro, login, emisión y validación de JWT RS256, búsqueda administrativa de clientes y gestión autorizada de roles
- `event-management`: creación y edición de eventos, publicación y despublicación, estados, visibilidad y consulta.
- `sales-inventory`: inicialización de inventario, disponibilidad, cierre de ventas y compra de tickets.
- `audit-logging`: registro y replicación de eventos HTTP, deduplicación, ACK y consulta administrativa.

### Modified Capabilities

- Ninguna.

## Impact

Servicios afectados por los contratos de Primera Entrega: `ms-identidad`, `ms-eventos`, `ms-ventas` y `ms-bitacora`. Los cambios abarcan APIs REST, mensajería RabbitMQ, autenticación JWT, credenciales para integraciones HTTP internas y persistencia local de outbox. Las credenciales para integraciones HTTP internas no equivalen a autenticación adicional a nivel de mensaje en RabbitMQ.

## Decisiones tomadas

1. **Estado `FINALIZADO`:** En la Primera Entrega no se implementa una transición automática ni un endpoint para finalizar eventos. El estado se contempla únicamente en las consultas y validaciones que ya define `contratos-v2.md`, sin agregar una forma de alcanzarlo.
2. **Simulador de pago (`422 PAYMENT_REJECTED`):** El disparador determinista de rechazo queda como detalle interno de diseño y pruebas de `ms-ventas`. No constituye un bloqueante de alcance ni modifica el flujo principal de compra exitosa definido para el MVP.
3. **Bitácora con RabbitMQ:** No se exige autenticación adicional a nivel de mensaje para los servicios emisores. Se aplica la topología acordada en `contratos-v2.md`, junto con publisher confirms, outbox, deduplicación y ACK de aplicación.
