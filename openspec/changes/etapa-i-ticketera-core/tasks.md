# Tasks

## 1. Identidad y acceso

- [ ] 1.1 [P1 - CAMINO FELIZ] Implementar registro, normalización de correo y respuestas contractuales; verificar registro válido y correo duplicado con tests de API.
- [ ] 1.2 [P1 - CAMINO FELIZ] Implementar login RS256 y emisión de JWT con treinta minutos de vigencia; verificar tokens válidos e inválidos con tests de API.
- [ ] 1.3 [P1 - CAMINO FELIZ] Implementar búsqueda de clientes y administración idempotente de `EVENT_OWNER`; verificar permisos y respuestas con tests.
- [ ] 1.4 [P1 - CAMINO FELIZ] Proveer la clave pública mediante entorno y aprovisionar el administrador inicial desde configuración; verificar rechazo ante configuración incompleta.

## 2. Gestión de eventos

- [ ] 2.1 [P1 - CAMINO FELIZ] Implementar creación, edición y consulta de borradores con visibilidad por rol; verificar validaciones, permisos y respuestas con tests.
- [ ] 2.2 [P1 - CAMINO FELIZ] Implementar estado de publicación, versiones, intentos y reintentos asíncronos; verificar éxito, rechazo permanente y resultado tardío con tests.
- [ ] 2.3 [P2 - COMPLEMENTO] Implementar despublicación y coordinación HTTP con cierre de ventas; verificar confirmación, ventas existentes, timeout y recuperación explícita.
- [ ] 2.4 [P1 - CAMINO FELIZ] Implementar consulta de estado y cambios de descripción; verificar que los estados acordados y las respuestas se preservan.

## 3. Inventario y compras

- [ ] 3.1 [P1 - CAMINO FELIZ] Implementar inicialización íntegra de inventario y la topología RabbitMQ acordada; verificar aceptación, rechazo y preservación de la versión anterior.
- [ ] 3.2 [P1 - CAMINO FELIZ] Implementar consulta pública de disponibilidad y existencia interna de eventos; verificar eventos inexistentes, no inicializados y ya iniciados.
- [ ] 3.3 [P1 - CAMINO FELIZ] Implementar cierre de ventas coordinado y compra íntegra; verificar numerados, no numerados, versiones y selección parcial.
- [ ] 3.4 [P1 - CAMINO FELIZ] Implementar idempotencia por Cliente y clave de operación; verificar repeticiones, resultados originales y reutilización con contenido distinto.
- [ ] 3.5 [P2 - COMPLEMENTO] Implementar el simulador de pago determinista y la respuesta `422`; verificar que ningún rechazo modifica inventario ni crea tickets.

## 4. Bitácora y auditoría

- [ ] 4.1 [P1 - CAMINO FELIZ] Implementar generación y persistencia de `INICIADA` y `CIERRE` en cada solicitud HTTP; verificar correlación y campos contractuales.
- [ ] 4.2 [P1 - CAMINO FELIZ] Implementar outbox local y replicación asíncrona a RabbitMQ; verificar publisher confirm, ACK y reintento por duplicado.
- [ ] 4.3 [P1 - CAMINO FELIZ] Implementar persistencia central deduplicada y consulta administrativa paginada; verificar filtros, orden descendente y metadatos.
- [ ] 4.4 [P2 - COMPLEMENTO] Implementar identificación de cierres incompletos sin alterar la respuesta funcional; verificar el comportamiento mediante tests de integración.

## 5. Integración del MVP

- [ ] 5.1 [P1 - CAMINO FELIZ] Verificar el flujo completo entre identidad, eventos, ventas y bitácora mediante tests de integración acordados.
- [ ] 5.2 [P1 - CAMINO FELIZ] Verificar los contratos HTTP y RabbitMQ principales con pruebas de unidad e integración del alcance definido.
- [ ] 5.3 [P1 - CAMINO FELIZ] Revisar que no existan implementaciones ni pruebas de devoluciones, colas masivas, recomendaciones o búsqueda avanzada en este cambio.

## Bloqueos de implementación

- **2.1:** Falta definir la normalización, comparación y reutilización de participantes mencionadas en el contrato.
- **2.2 y 3.1:** Falta definir la topología de la DLQ de inicialización: exchange, tipo, routing key, cola y binding.
