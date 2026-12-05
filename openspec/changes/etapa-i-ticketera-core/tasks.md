# Tasks

## 0. Esquemas Base y Estructura de Servicios

- [x] 0.1 Generar la estructura base de los cuatro proyectos Spring Boot (puertos `8081` a `8084`) y sus archivos `application.yml`.
- [x] 0.2 Generar las migraciones SQL iniciales para las cuatro bases PostgreSQL, tomando como referencia `contratos-v2.md`, `design.md` y `ADRs.md`, sin implementar todavía lógica de negocio.
- [x] 0.3 Crear la migración V2 de `ms-eventos` para ampliar el esquema de gestión de eventos, incorporando participantes, asociaciones, zonas y asientos.

## 1. Identidad y acceso

- [x] 1.1 [P1 - CAMINO FELIZ] Implementar registro, normalización de correo y respuestas contractuales; verificar registro válido y correo duplicado con tests de API.
- [x] 1.2 [P1 - CAMINO FELIZ] Implementar login RS256 y emisión de JWT con treinta minutos de vigencia; verificar tokens válidos e inválidos con tests de API.
- [x] 1.3 [P1 - CAMINO FELIZ] Implementar búsqueda de clientes y administración idempotente de `EVENT_OWNER`; verificar permisos y respuestas con tests.
- [x] 1.4 [P1 - CAMINO FELIZ] Proveer la clave pública mediante entorno y aprovisionar el administrador inicial desde configuración; verificar rechazo ante configuración incompleta.

## 2. Gestión de eventos

- [x] 2.1 [P1 - CAMINO FELIZ] Implementar creación, edición y consulta de borradores con visibilidad por rol; verificar validaciones, permisos y respuestas con tests.
- [x] 2.2 [P1 - CAMINO FELIZ] Implementar estado de publicación, versiones, intentos y reintentos asíncronos; verificar éxito, rechazo permanente y resultado tardío con tests.
- [x] 2.3 [P2 - COMPLEMENTO] Implementar despublicación y coordinación HTTP con cierre de ventas; verificar confirmación, ventas existentes, timeout y recuperación explícita.
- [x] 2.4 [P1 - CAMINO FELIZ] Implementar consulta de estado y cambios de descripción; verificar que los estados acordados y las respuestas se preservan.
- [ ] 2.5 [P1 - CAMINO FELIZ] Implementar la auditoría HTTP de Eventos como emisor (`service: events`) según `contratos-v2.md`, sección 3: generación y persistencia de `INICIADA` y `CIERRE` en cada solicitud HTTP, outbox local con publicación directa de respaldo, replicación asíncrona a RabbitMQ y ACK de aplicación de Bitácora en `events.audit.ack`; en la ruta interna `GET /api/v1/internal/events/{eventId}/existence`, registrar `parentCorrelationId` solo con `X-Service-Token` válido, y enviar `X-Parent-Correlation-Id` en las llamadas internas a Entradas/Ventas. Verificar correlación, campos contractuales, publisher confirm, ACK, reintento por duplicado y el padre validado.

## 3. Inventario y compras

- [x] 3.1 [P1 - CAMINO FELIZ] Implementar inicialización íntegra de inventario y la topología RabbitMQ acordada; verificar aceptación, rechazo y preservación de la versión anterior.
- [x] 3.2 [P1 - CAMINO FELIZ] Implementar consulta pública de disponibilidad y existencia interna de eventos; verificar eventos inexistentes, no inicializados y ya iniciados.
- [x] 3.3 [P1 - CAMINO FELIZ] Implementar cierre de ventas coordinado y compra íntegra; verificar numerados, no numerados, versiones y selección parcial.
- [x] 3.4 [P1 - CAMINO FELIZ] Implementar idempotencia por Cliente y clave de operación; verificar repeticiones, resultados originales y reutilización con contenido distinto.
- [x] 3.5 [P2 - COMPLEMENTO] Implementar el simulador de pago determinista y la respuesta `422`; verificar que ningún rechazo modifica inventario ni crea tickets.
- [ ] 3.6 [P1 - CAMINO FELIZ] Implementar la auditoría HTTP de Entradas/Ventas como emisor (`service: sales`) según `contratos-v2.md`, sección 3: generación y persistencia de `INICIADA` y `CIERRE` en cada solicitud HTTP, outbox local con publicación directa de respaldo, replicación asíncrona a RabbitMQ y ACK de aplicación de Bitácora en `sales.audit.ack`; en la ruta interna `POST /api/v1/internal/events/{eventId}/sales-close`, registrar `parentCorrelationId` solo con `X-Service-Token` válido, y enviar `X-Parent-Correlation-Id` en las llamadas internas a Eventos. Verificar correlación, campos contractuales, publisher confirm, ACK, reintento por duplicado y el padre validado.

## 4. Bitácora y auditoría

> Alcance: las tareas 4.1 y 4.2 cubren Identidad (`service: identity`) y Bitácora (`service: audit`) como emisores. La sección 3 de `contratos-v2.md` sigue aplicando a todos los emisores; la auditoría de Eventos y de Entradas/Ventas queda pendiente en las tareas 2.5 y 3.6. La tarea 5.1 verifica el circuito entre servicios reales y no sustituye esas implementaciones.

- [x] 4.1 [P1 - CAMINO FELIZ] Implementar generación y persistencia de `INICIADA` y `CIERRE` en cada solicitud HTTP de Identidad y Bitácora; verificar correlación y campos contractuales.
- [x] 4.2 [P1 - CAMINO FELIZ] Implementar outbox local y replicación asíncrona a RabbitMQ en Identidad y Bitácora; verificar publisher confirm, ACK y reintento por duplicado.
- [x] 4.3 [P1 - CAMINO FELIZ] Implementar persistencia central deduplicada y consulta administrativa paginada; verificar filtros, orden descendente y metadatos.
- [x] 4.4 [P2 - COMPLEMENTO] Implementar identificación de cierres incompletos sin alterar la respuesta funcional; verificar el comportamiento mediante tests de integración.

## 5. Integración del MVP

- [ ] 5.1 [P1 - CAMINO FELIZ] Preparar el entorno reproducible de integración con PostgreSQL y RabbitMQ mediante Docker Compose, aplicar las migraciones y cargar los datos y credenciales de prueba; incorporar las implementaciones de los cuatro microservicios y verificar el flujo completo, incluida la auditoría correlacionada y la persistencia central. Comprobar que el entorno pueda restablecerse para repetir las pruebas.
- [ ] 5.2 [P1 - CAMINO FELIZ] Verificar los contratos HTTP y RabbitMQ principales con pruebas de unidad e integración del alcance definido, ejecutadas por cada integrante sobre sus microservicios y dependencias, y pruebas de integración multi-servicio para validar el flujo completo cuando estén disponibles las cuatro implementaciones. Comprobar la disponibilidad de la infraestructura requerida y la repetibilidad de las pruebas.
- [ ] 5.3 [P1 - CAMINO FELIZ] Revisar que no existan implementaciones ni pruebas de devoluciones, colas masivas, recomendaciones o búsqueda avanzada en este cambio.
