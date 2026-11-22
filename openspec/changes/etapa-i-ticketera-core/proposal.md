# Proposal

## Why

La consigna requiere una ticketera virtual que permita a organizadores publicar eventos y a clientes comprar entradas, manteniendo la integridad del inventario y habilitando la operación administrativa. El proyecto aún no tiene implementación ni capacidades especificadas; Etapa I debe establecer un núcleo funcional, verificable y sencillo de extender en las etapas posteriores.

## What Changes

- Incorporar identidad y autorización para Administrador, Event Owner y Cliente, con navegación pública de eventos y controles por rol.
- Incorporar gestión de eventos, oferta de entradas y publicación con confirmación asíncrona de inventario; permitir consultar eventos publicados y sus estados operativos.
- Incorporar inventario numerado y general por zona, disponibilidad, compra atómica e idempotente, pago simulado y consulta de tickets e historial del cliente.
- Incorporar bitácora durable de solicitudes HTTP, centralización asíncrona y consulta administrativa para analizar resultados y tiempos.
- Proveer mockups de los flujos principales, pruebas de unidad e integración, datos iniciales variados y un entorno reproducible para desarrollo y evaluación.
- Mantener fuera de Etapa I las recomendaciones y el caché de Etapa II, y las devoluciones, la cola de ventas masivas, la búsqueda avanzada y las pruebas de estrés de Etapa III. No se propone construir un frontend completo.

## Capabilities

### New Capabilities
- `identity-access`: Registro e inicio de sesión, JWT stateless, roles y autorización de usuarios.
- `event-management`: Creación y edición de eventos, consulta pública, permisos por propietario y ciclo de publicación coordinado con inventario.
- `ticket-sales`: Inventario numerado y por zona, disponibilidad, compras sin sobreventa, idempotencia, pago simulado, emisión e historial de tickets.
- `request-audit`: Registro durable de solicitudes HTTP, centralización asíncrona, consulta y análisis administrativo de resultado y duración.

### Modified Capabilities

Ninguna. El repositorio no tiene specs existentes.

## Impact

- Repositorio sin implementación existente; se incorporarán servicios Spring Boot en Java 21 y persistencia PostgreSQL con propiedad de datos por servicio.
- Se añadirá RabbitMQ para publicación asíncrona de la configuración de inventario y centralización de bitácora.
- Se definirán APIs REST independientes con autenticación JWT local y un entorno reproducible mediante Docker Compose.
- Los entregables incluyen specs, diseño, tareas, mocks, pruebas y documentación del flujo de contribución y evaluación.
