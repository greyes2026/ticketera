# Tasks

## 1. Infraestructura y configuración compartida

- [ ] 1.1 Crear la estructura Java 21/Spring Boot y la configuración compartida de los cuatro servicios; verificar compilación limpia de cada servicio por separado.
- [ ] 1.2 Configurar Docker Compose con PostgreSQL, bases lógicas separadas para Identidad, Eventos, Entradas/Ventas y Bitácora, RabbitMQ y health checks; verificar reinicio limpio sin volúmenes previos y sin credenciales en código.
- [ ] 1.3 Configurar la clave privada RS256 solo para Identidad y la clave pública para los servicios validadores, más la credencial de servicio compartida por entorno; verificar que los secretos no aparecen en código ni respuestas HTTP.
- [ ] 1.4 Crear migraciones versionadas por servicio y configuración Hibernate de validación de esquema; verificar inicialización desde cero y que cada migración no permite escritura cruzada entre bases.
- [ ] 1.5 Configurar la topología RabbitMQ acordada para publicación, resultados y publicación efectiva; configurar DLQ, auditoría y ACK una vez acordados sus nombres y bindings. Verificar colas durables y enrutamiento conforme a los acuerdos.
- [ ] 1.6 Configurar las pruebas de integración de PostgreSQL y RabbitMQ reales para CI; verificar build, unitarias, HTTP e integración en un entorno limpio.

**Ejecución paralela:** 1.1-1.4 pueden comenzar en paralelo cuando se definan los nombres de los módulos. **Dependencias:** 1.2 depende de las bases y puertos acordados en 1.1; 1.5 usa la topología de publicación documentada en contratos-v2.md y requiere acordar exchange, cola, routing key y binding de la DLQ, y exchanges, colas, routing keys y bindings de auditoría y ACK por servicio; 1.6 depende de 1.2 y de los módulos existentes.

## 2. Identidad

### Flujo vertical: registro, login y JWT

- [ ] 2.1 Implementar persistencia de cuentas con correo normalizado único y contraseña BCrypt, asignando `CLIENTE` a nuevos registros; verificar registro exitoso, duplicado `409`, request inválido `400` y ausencia de credenciales sensibles.
- [ ] 2.2 Implementar `POST /api/v1/auth/login` y emitir JWT RS256 stateless de 30 minutos con `sub`, `roles` y `exp`; verificar login válido, credenciales inválidas `401`, request inválida `400` y vencimiento.
- [ ] 2.3 Configurar los demás servicios para validar firma, expiración y roles localmente sin consultar Identidad por request; verificar token válido, vencido y ausente con pruebas HTTP.
- [ ] 2.4 Implementar aprovisionamiento inicial idempotente de `ADMINISTRADOR` desde entorno sin sobrescribir cuentas existentes; verificar arranque con configuración, arranque con administrador existente y fallo explícito si falta configuración.

### Bordes finos: roles y documentación local

- [ ] 2.5 Implementar búsqueda de clientes y asignación/revocación idempotente de `EVENT_OWNER` solo por `ADMINISTRADOR`; verificar conservación de `CLIENTE`, acumulación de roles y rechazo de asignar `ADMINISTRADOR`.
- [ ] 2.6 Aplicar `401 UNAUTHORIZED`, `403 FORBIDDEN` y `400 INVALID_REQUEST` con mensajes y `correlationId` a autenticación y gestión de roles; verificar que los claims antiguos siguen vigentes hasta expirar después de un cambio de rol.
- [ ] 2.7 Añadir las pruebas unitarias e HTTP propias de registro, login, roles y bootstrap; verificar unicidad, BCrypt y todos los escenarios protegidos sin modificar otros servicios.

**Ejecución paralela:** 2.1-2.2 pueden avanzar en paralelo una vez disponible la base de Identidad y la configuración RS256 de 1.3. 2.5-2.7 pueden avanzar en paralelo después de 2.1-2.2. **Dependencias:** 2.3 está bloqueada por 1.3 y por el esquema de claims acordado; los demás servicios dependen de 2.2-2.3 para pruebas protegidas.

## 3. Eventos

### Flujo vertical: borrador, publicación y descubrimiento

- [ ] 3.1 Crear el modelo y las migraciones de eventos, categorías, participantes normalizados, ubicación y oferta versionada; verificar catálogo inicial, relaciones y validaciones unitarias.
- [ ] 3.2 Implementar creación de borradores por `EVENT_OWNER` y reemplazo completo de borradores por propietario o Administrador; verificar respuesta `201/200`, propiedad derivada del JWT, rechazos `400/403/404` y rechazo síncrono de números de asiento duplicados, sin rechazar sincrónicamente `zoneId` duplicados.
- [ ] 3.3 Implementar edición solo de descripción después de venta y restricciones de edición de borrador/oferta según propiedad y estado; verificar que los cambios prohibidos no mutan el evento.
- [ ] 3.4 Implementar `GET /api/v1/internal/events/{eventId}/existence` interno con credencial de servicio compartida; verificar `200 exists:true`, `404 EVENT_NOT_FOUND` y ausencia de exposición pública o de JWT de usuario.
- [ ] 3.5 Implementar publicación idempotente con incremento de versión, estado `PENDIENTE_PUBLICACION` y outbox transaccional; verificar `202`, repetición sin duplicar versión/outbox y estado existente.
- [ ] 3.6 Implementar el publicador durable del comando de inicialización a RabbitMQ con confirms y verificación de enrutamiento; verificar que eventos pendientes no son públicos y que falla o devolución conserva el outbox.
- [ ] 3.7 Implementar el consumidor de resultados de inicialización y la transición a `PUBLICADO` solo ante `SUCCESS`; verificar publicación pública posterior a éxito y permanencia en `PENDIENTE_PUBLICACION` o `ERROR_PUBLICACION` en fallos.
- [ ] 3.8 Implementar la notificación durable `event.published` tras `SUCCESS` y su outbox idempotente; verificar que Entradas/Ventas pueda habilitar compras solo después de procesarla.
- [ ] 3.9 Implementar listado público paginado y detalle público para eventos publicados/futuros; verificar filtros, visibilidad, cierre de venta al inicio y datos sin oferta ni configuración interna.
- [ ] 3.10 Derivar `FINALIZADO` al alcanzar el inicio local y mantener consultables por propietario/Administrador e historial de compradores los eventos iniciados; verificar que no aparecen como venta pública.

### Bordes finos: resultados, reintentos, corrección y cierre

- [ ] 3.11 Implementar consulta de estado de publicación y correlación de resultados por evento, versión, `attemptId` y `retryNumber`; verificar deduplicación de duplicados, resultados tardíos y respuestas obsoletas.
- [ ] 3.12 Implementar hasta tres reintentos lógicos automáticos con espera creciente para `TECHNICAL_ERROR` y timeout posterior a confirmación/enrutamiento; verificar que reentregas y reenvíos no incrementan el contador.
- [ ] 3.13 Persistir `ERROR_PUBLICACION` y la copia terminal a DLQ en una sola transacción local; verificar entrega terminal, conservación en outbox si confirmación o enrutamiento falla y reenvío sin reprocesar inventario.
- [ ] 3.14 Implementar reintento manual con nuevo `attemptId` solo después de fallos transitorios agotados; verificar rechazo manual `409` después de `REJECTED` y conservación de la misma versión.
- [ ] 3.15 Implementar corrección a `BORRADOR` y republicación con versión nueva después de `REJECTED`; verificar aislamiento de versiones y bloqueo de cambios después de una venta.
- [ ] 3.16 Implementar despublicación mediante consumo del cierre interno de Entradas/Ventas con autorización por propietario/Administrador; verificar rechazo con ventas, confirmación sin ventas, `503 SALES_CLOSE_UNCONFIRMED` y conservación de `PUBLICADO` ante timeout o respuesta interna `500`/`503`, y `500 INTERNAL_ERROR` ante fallo de persistencia local después de `200 CLOSED`.
- [ ] 3.17 Cargar datos demo idempotentes variados por tipo, categoría, participantes y ubicación argentina; verificar cantidad y diversidad sin duplicar al reiniciar.
- [ ] 3.18 Añadir las pruebas HTTP e integración propias de eventos, publicación, reintentos, cierre y descubrimiento; verificar errores comunes y ausencia de publicación antes de `SUCCESS`.

**Ejecución paralela:** 3.1-3.4 pueden comenzar después de 1.1/1.4 y en paralelo con Identidad. 3.9-3.10 dependen del modelo 3.1 y pueden avanzar independientemente de RabbitMQ. 3.11-3.16 dependen de 3.5-3.8 y del acuerdo de mensajería. **Dependencias:** publicación 3.5-3.8 requiere 1.5 y el consumidor de Entradas/Ventas; 3.4 requiere X-Service-Token definido en 1.3; despublicación 3.16 requiere el cierre interno de Entradas/Ventas.

## 4. Entradas/Ventas

### Flujo vertical: inventario, disponibilidad y compra

- [ ] 4.1 Crear inventario versionado de asientos numerados y zonas generales con precio ARS y snapshot descriptivo recibido al publicar; verificar aprovisionamiento único y reemplazo íntegro sin ventas.
- [ ] 4.2 Implementar el consumidor durable de inicialización por `eventId + configurationVersion`; verificar validación defensiva de zonas o asientos duplicados con `REJECTED / INVALID_CONFIGURATION`, unicidad operativa, deduplicación por versión y respuesta persistida existente ante reentregas.
- [ ] 4.3 Implementar `GET /api/v1/events/{eventId}/availability` pública sin autenticación; verificar disponibilidad después de inicialización antes de `SUCCESS`, versiones operativas, precios y asientos identificados por zona/número.
- [ ] 4.4 Implementar la verificación interna de existencia sin inventario operativo mediante `GET /api/v1/internal/events/{eventId}/existence`; verificar `INVENTORY_NOT_INITIALIZED`, `EVENT_NOT_FOUND`, `503` ante fallos y ausencia de JWT de usuario.
- [ ] 4.5 Implementar la notificación durable de venta efectiva y habilitación por `eventId + configurationVersion`; verificar que duplicados son idempotentes y que compras antes de la notificación reciben `SALE_NOT_OPEN`.
- [ ] 4.6 Implementar `POST /api/v1/purchases` con `Idempotency-Key`, selección completa y autorización `CLIENTE`; verificar requests válidos `201`, inválidos `400`, autenticación `401`, rol `403` y versión obsoleta `409`.
- [ ] 4.7 Implementar compra atómica, precio autoritativo, inventario, pago simulado y tickets con snapshots históricos; verificar aprobación, rechazo completo y ausencia de sobreventa.
- [ ] 4.8 Implementar historial paginado y detalle exclusivo del Cliente; verificar snapshot histórico, paginación y el mismo `404 PURCHASE_NOT_FOUND` para compra ajena o inexistente.
- [ ] 4.9 Implementar el endpoint interno de cierre efectivo en Entradas/Ventas, coordinado con compras e independiente del cliente de Eventos; verificar cierre sin ventas, rechazo con ventas y ambas ramas posibles de la carrera compra/cierre.

### Bordes finos: idempotencia, concurrencia y errores

- [ ] 4.10 Implementar persistencia indefinida de la clave por Cliente y huella canónica del request; verificar repetición idéntica exitosa/rechazada y `IDEMPOTENCY_KEY_REUSED` para payload distinto.
- [ ] 4.11 Implementar espera concurrente de una operación con la misma clave y respuesta `202 IDEMPOTENCY_REQUEST_IN_PROGRESS` con `Retry-After` cuando vence el límite de espera; verificar que solo una solicitud evalúa pago e inventario.
- [ ] 4.12 Implementar rechazo completo por ítems indisponibles con detalle de asientos y zonas; verificar que no se crea compra ni se modifica inventario si falla cualquier ítem.
- [ ] 4.13 Implementar pago rechazado determinista solo en pruebas/desarrollo, sin compra ni decremento; verificar persistencia idempotente del resultado rechazado.
- [ ] 4.14 Implementar la actualización condicionada de cupos generales y la restricción única de asiento más locks ordenados; verificar concurrencia real del mismo asiento y del último cupo.
- [ ] 4.15 Implementar tratamiento de inventario operativo anterior ante fallos de reemplazo y rechazo de sustitución con ventas; verificar conservación íntegra de la versión anterior.
- [ ] 4.16 Implementar el límite `now >= startsAt` en disponibilidad y nuevas compras; verificar `409 EVENT_ALREADY_STARTED` con inventario operativo, `409 SALE_NOT_OPEN` en compras nuevas y reproducción del resultado idempotente guardado aun después del inicio.
- [ ] 4.17 Añadir las pruebas propias de disponibilidad, idempotencia, concurrencia, pago, snapshots e historial; verificar integración con PostgreSQL real y ausencia de mutaciones parciales.

**Ejecución paralela:** 4.1-4.4 pueden comenzar después de 1.1/1.4 y antes de recibir el flujo completo de Eventos. 4.6-4.8 pueden avanzar en paralelo con 3.9 una vez definido el modelo de compra. 4.10-4.17 pueden avanzar como bordes finos después del flujo base. **Dependencias:** 4.2-4.5 dependen de la topología de publicación de 1.5 y del contrato de mensajería; 4.4 depende de 3.4 y de 1.3; 4.9 depende del contrato HTTP interno de cierre, de la configuración de credenciales de 1.3 y de la coordinación con compras, no de 3.16; la integración de 3.16 requiere 4.9. 4.6-4.7 dependen de 2.3 para JWT.

## 5. Bitácora

### Flujo vertical: inicio, cierre y consulta

- [ ] 5.1 Implementar el filtro HTTP previo a autenticación que asigna correlación y persiste `INICIADA` más outbox local antes de continuar; verificar orden, campos y correlación común, sin registrar el padre en `INICIADA`.
- [ ] 5.2 Implementar fallback directo a RabbitMQ del inicio si falla persistencia local y responder `503` solo si falla el fallback; verificar que autenticación y negocio no se ejecutan en ese caso.
- [ ] 5.3 Implementar el cierre HTTP con resultado de autenticación, estado HTTP, duración y correlación padre; verificar vocabulario `AUTHENTICATED`, `UNAUTHENTICATED` y `NOT_REQUIRED`, envío de `X-Parent-Correlation-Id` por el emisor y registro del padre solo tras validar la credencial interna, rechazo con credencial ausente/inválida y padre `null` en rutas públicas o sin padre validado.
- [ ] 5.4 Implementar persistencia central asíncrona de inicio/cierre por RabbitMQ con deduplicación por correlación y tipo; verificar asociación fuera de orden y ACK de aplicación después de persistir.
- [ ] 5.5 Implementar la consulta `GET /api/v1/admin/audit-logs` paginada y filtrable solo para `ADMINISTRADOR`; verificar eventos independientes, filtros, orden descendente y exclusión de secretos.
- [ ] 5.6 Identificar registros `INICIADA` sin cierre como incompletos tras un umbral holgadamente mayor que el timeout legítimo; verificar reporte administrativo sin inferir fallos de negocio.

### Bordes finos: fallbacks, ACK y retención

- [ ] 5.7 Implementar fallback directo a RabbitMQ del cierre ante cualquier fallo local, conservando el resultado funcional; verificar que falla local + RabbitMQ conserva el resultado y permite identificar el inicio incompleto.
- [ ] 5.8 Implementar colas durables de confirmaciones por servicio y ACK con `service`, `correlationId` y `eventType` una vez acordada su topología; verificar deduplicación central y conservación del outbox hasta procesar el ACK.
- [ ] 5.9 Implementar reintento del outbox hasta recibir ACK, incluyendo pérdida del ACK y redelivery; verificar que publisher confirm no reemplaza la confirmación de persistencia central.
- [ ] 5.10 Verificar que cuerpos, contraseñas y tokens quedan excluidos de los registros y de la consulta; probar fallos de ambos mecanismos sin alterar respuestas ya iniciadas.
- [ ] 5.11 Verificar retención académica sin borrado manual ni purga automática y ausencia de eliminación en la API; verificar consultas de registros históricos.
- [ ] 5.12 Añadir las pruebas propias de inicio/cierre, fallback, asociación fuera de orden, ACK, deduplicación y consulta administrativa.

**Ejecución paralela:** 5.1-5.3 pueden implementarse dentro de cada servicio en paralelo una vez disponibles su filtro común y su base local. 5.4-5.9 pueden avanzar en paralelo con la implementación de servicios emisores. **Dependencias:** 5.1-5.3 dependen de 1.2/1.4 y de acordar la topología de auditoría para su fallback; 5.4 requiere consumidores y outbox implementados por los productores y la topología de auditoría acordada; 5.5 requiere 2.3 y 5.4; 5.8-5.9 dependen del acuerdo pendiente sobre la topología de confirmaciones.

## 6. Integración y validación integral

- [ ] 6.1 Ejecutar desde Compose el flujo registro/login, creación, publicación, inicialización, disponibilidad, compra e historial; verificar resultados finales y ausencia de sobreventa.
- [ ] 6.2 Ejecutar pruebas concurrentes de mismo asiento, último cupo y compra frente a despublicación; verificar una sola venta por asiento, ausencia de sobrecupo y una sola rama posible según confirmación.
- [ ] 6.3 Ejecutar pruebas de caída y recuperación de RabbitMQ para outbox de publicación y auditoría; verificar reenvío con mismos identificadores y ACK perdido sin duplicación lógica.
- [ ] 6.4 Ejecutar smoke test de inicio/cierre de auditoría y consulta administrativa; verificar correlación, duración, estados HTTP, fallbacks y registros incompletos.
- [ ] 6.5 Ejecutar CI desde volumen vacío y verificar build, migraciones, unitarias, HTTP e integración sin datos ni volúmenes previos.
