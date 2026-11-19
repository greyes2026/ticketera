# Tasks

Las tasks numeradas son unidades de trabajo y verificación; no representan esfuerzos equivalentes ni estimaciones temporales.

## 1. Base reproducible del proyecto

- [ ] 1.1 Crear la estructura de servicios Spring Boot y configuración común de Java 21; verificar que cada servicio compila en un checkout limpio.
- [ ] 1.2 Definir Docker Compose para PostgreSQL y RabbitMQ con health checks y configuración externa; verificar que ambos servicios quedan saludables sin credenciales hardcodeadas.
- [ ] 1.3 Configurar migraciones versionadas y validación de esquema Hibernate por base lógica; verificar que cada base se inicializa desde cero.

## 2. Identidad y autorización

- [ ] 2.1 Crear persistencia de cuentas y roles con correo normalizado único y hash BCrypt; verificar unicidad e imposibilidad de recuperar contraseñas en claro con pruebas.
- [ ] 2.2 Implementar registro de Cliente, login JWT de 30 minutos y validación stateless con roles; verificar claims, expiración y respuestas 401/403 con pruebas HTTP.
- [ ] 2.3 Implementar búsqueda de cliente y asignación/revocación idempotente de `EVENT_OWNER` solo por Administrador; verificar permisos, acumulación de roles y rechazo de asignar `ADMINISTRADOR` con pruebas.
- [ ] 2.4 Implementar aprovisionamiento inicial de Administrador por entorno; verificar creación, no sobrescritura y fallo explícito al faltar configuración mediante pruebas.
- [ ] 2.5 Documentar registro, login, roles y aprovisionamiento en el contrato REST; verificar que los ejemplos no contienen secretos reales.

## 3. Gestión y descubrimiento de eventos

- [ ] 3.1 Crear modelo y migraciones de eventos con tipo, categoría, participantes reutilizables, ubicación, borrador y oferta versionada; verificar validaciones y relaciones con pruebas unitarias.
- [ ] 3.2 Implementar creación y edición del evento/oferta en `BORRADOR`, edición de solo descripción después de ventas y autorización por propietario/Administrador; verificar límites de permisos y cambios permitidos con pruebas HTTP.
- [ ] 3.3 Implementar listado público paginado y ordenado por inicio, detalle con visibilidad por rol y cierre de venta al inicio del evento; verificar filtros de estado y fechas con pruebas.
- [ ] 3.4 Implementar despublicación solo tras confirmar el cierre de ventas sin ventas previas en Entradas/Ventas y derivación de `FINALIZADO` al inicio; verificar rechazo del cierre tras una venta, resultado incierto ante timeout, que los eventos iniciados no admitan nuevas compras ni aparezcan en el listado público de venta, y que sigan consultables por el propietario y el Administrador, además de accesibles a compradores desde su historial.
- [ ] 3.5 Cargar al menos 20 eventos ficticios idempotentemente, variados por tipo, categoría, participantes y ubicación en Argentina; verificar conteo y diversidad tras reiniciar el entorno.
- [ ] 3.6 Documentar capacidades y permisos de Eventos en el contrato REST; verificar rutas y respuestas con pruebas HTTP.

## 4. Inventario, compras y tickets

- [ ] 4.1 Crear inventario de asientos numerados y zonas con cupo/precio ARS, ligado a evento y versión, e incluir snapshot descriptivo recibido al publicar; verificar aprovisionamiento repetido sin duplicados.
- [ ] 4.2 Implementar consulta pública de disponibilidad y versión de configuración; verificar precios, asientos y cupos solo para eventos publicados dentro de la ventana de venta.
- [ ] 4.3 Implementar `POST /purchases` con clave idempotente por Cliente y huella de request, validación de versión y venta abierta, y compra completa en una transacción coordinada con el cierre efectivo de ventas; verificar que requests inválidos, obsoletos, con ventas cerradas o parcialmente indisponibles no mutan inventario.
- [ ] 4.4 Implementar la simulación de pago aprobada por defecto y rechazo determinista solo en pruebas/desarrollo; verificar rechazo persistido idempotentemente sin compra ni decremento de inventario.
- [ ] 4.5 Implementar emisión de tickets y endpoints de historial/detalle exclusivos del Cliente dueño; verificar snapshots, paginación y respuesta 404 al consultar compras ajenas.
- [ ] 4.6 Ejecutar pruebas de integración concurrentes contra PostgreSQL para el mismo asiento, último cupo general y compra frente a cierre de ventas; verificar una sola venta por asiento, ausencia de sobrecupo, atomicidad de cada pedido y ambos resultados posibles de la carrera con despublicación.
- [ ] 4.7 Documentar compra, disponibilidad, errores e historial en el contrato REST; verificar ejemplos de clave idempotente y respuestas 201/409/422.

## 5. Publicación asíncrona de inventario

- [ ] 5.1 Implementar outbox de Eventos y publicación idempotente por evento/versión que responda 202; verificar que estado pendiente y comando se persisten juntos y que requests repetidos no duplican outbox.
- [ ] 5.2 Implementar comando durable de aprovisionamiento y resultado de Entradas/Ventas por RabbitMQ; verificar creación única de inventario y transición a `PUBLICADO` solo tras confirmación.
- [ ] 5.3 Implementar tres reintentos automáticos con espera creciente, DLQ y reintento manual con nuevo ID de intento para la misma versión; verificar recuperación sin duplicación.
- [ ] 5.4 Implementar retorno a `BORRADOR` para corregir y republicar con una versión nueva; verificar aislamiento entre versiones y bloqueo tras una venta.
- [ ] 5.5 Probar recuperación de outbox tras caída de RabbitMQ y todo el flujo publish → disponibilidad; verificar que eventos pendientes no aparecen públicamente.

## 6. Bitácora durable y consulta administrativa

- [ ] 6.1 Implementar filtro HTTP previo a autenticación que asigne correlación y persista inicio más outbox local; verificar orden, campos y duración con pruebas.
- [ ] 6.2 Implementar fallback inicial a RabbitMQ con publisher confirm y respuesta 503 si ambos registros fallan; verificar que no se ejecuta autenticación ni negocio en ese caso.
- [ ] 6.3 Implementar cierre de bitácora con fallback directo a RabbitMQ ante cualquier fallo de persistencia local, identificación de solicitudes incompletas con umbral conservador y replicación asíncrona idempotente; verificar cierre local y fallback, fallo de ambos mecanismos sin alterar la respuesta, reporte del error, asociación fuera de orden, deduplicación y reintento de pendientes persistidos. Publisher confirm no implica persistencia central.
- [ ] 6.4 Implementar almacenamiento y consulta central paginada, filtros y autorización exclusiva de Administrador; verificar deduplicación, exclusión de secretos y filtros con pruebas.
- [ ] 6.5 Probar consulta administrativa de logs y propagación del ID de correlación en los servicios; verificar resultado y duración de solicitudes exitosas y rechazadas.

## 7. Entregables y validación integral

- [ ] 7.1 Preparar mockups navegables de publicación/estado, descubrimiento, compra/conflicto y consulta de tickets/bitácora; verificar que cubren los flujos acordados sin constituir un frontend completo.
- [ ] 7.2 Configurar CI para un entorno limpio con PostgreSQL y RabbitMQ y ejecutar build, pruebas unitarias, HTTP e integración; verificar que el pipeline termina correctamente sin volúmenes previos.
- [ ] 7.3 Crear `CONTRIBUTE.md` con ramas, requisitos, comandos de Compose y pruebas/CI; verificar cada comando documentado desde un checkout limpio y usar solo credenciales de entorno.
- [ ] 7.4 Ejecutar smoke test integrado desde Compose para registro/login, publicación, disponibilidad, compra, historial y consulta de bitácora; verificar resultados finales y ausencia de sobreventa.
