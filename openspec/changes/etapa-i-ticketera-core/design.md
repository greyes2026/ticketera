# Design

## Context

Ver `proposal.md` para la motivación y las cuatro capabilities del cambio; los contratos de comportamiento están en `specs/identity-access`, `specs/event-management`, `specs/ticket-sales` y `specs/request-audit`. El repositorio no tiene implementación existente. Las restricciones principales son Java 21, Spring Boot, Hibernate, PostgreSQL, RabbitMQ, microservicios con APIs REST independientes y un MVP académico que debe preservar inventario, idempotencia y auditoría sin incorporar dependencias de Etapas II/III.

## Goals / Non-Goals

**Goals:**
- Mantener límites claros de propiedad de datos entre Identidad, Eventos, Entradas/Ventas y Bitácora.
- Hacer transaccionales las decisiones de compra y asíncrona la preparación del inventario y la centralización de auditoría.
- Hacer reproducibles el despliegue y las pruebas con Docker Compose y dependencias reales.

**Non-Goals:**
- No implementar API Gateway, proveedor de pagos, reservas de inventario, frontend completo ni control de acceso por QR.
- No introducir caché, recomendaciones, cola de admisión masiva, devoluciones ni búsquedas avanzadas.
- No prometer entrega exactamente una vez en RabbitMQ; se usa entrega al menos una vez con consumidores idempotentes.

## Decisions

### Servicios y propiedad de datos

- **Identidad** es dueña de cuentas y roles; emite JWT y administra el aprovisionamiento inicial de Administrador.
- **Eventos** es dueño de los datos descriptivos, borradores, ofertas deseadas y estados/versiones de publicación. Guarda la oferta necesaria para editar y reintentar una publicación, pero no disponibilidad, asientos vendidos ni cupos operativos.
- Eventos controla el catálogo de categorías principales y mantiene participantes reutilizables con nombres normalizados. La ubicación del MVP se limita a Argentina; cada fecha/hora se interpreta en la hora local del lugar.
- **Entradas/Ventas** es dueño de inventario, compras, resultados idempotentes y tickets emitidos. Conserva una instantánea histórica de los campos del evento necesarios para el ticket, no una copia operativa de Eventos.
- **Bitácora** es dueña del registro central de solicitudes. Cada servicio conserva sus registros locales y su outbox hasta que la centralización sea confirmada.
- Cada servicio usa una base lógica separada en una misma instancia PostgreSQL académica. Ningún servicio lee o escribe tablas de otro servicio; los intercambios se hacen por HTTP o RabbitMQ.
- Se usa `/api/v1` en cada base URL de servicio. No se agrega un API Gateway; un proxy de borde es opcional y no contiene lógica de negocio.

### Identidad y seguridad

- Identidad emite JWT de 30 minutos con los roles vigentes; los demás servicios verifican firma, vencimiento y claims localmente. No hay sesión de servidor, refresh token ni introspección por request.
- Para evitar compartir una clave capaz de emitir tokens, se recomienda firma asimétrica RS256: la clave privada solo está disponible para Identidad y los servicios validadores reciben la clave pública. Las claves y credenciales se configuran fuera del código.
- La contraseña se almacena con BCrypt. El registro crea `CLIENTE`; el Administrador puede agregar o revocar `EVENT_OWNER`. La creación del primer Administrador se ejecuta idempotentemente al iniciar Identidad y no sobrescribe cuentas existentes.
- Los cambios de rol no invalidan JWT emitidos; los claims antiguos siguen vigentes hasta el vencimiento. Este límite de hasta 30 minutos se acepta para evitar una lista de revocación.

### Inventario y compra

- La configuración versionada de Eventos se envía en un comando durable de outbox. `eventId + versionConfiguracion` identifica el inventario a aprovisionar; un índice único y el consumidor idempotente impiden duplicarlo en reentregas.
- El comando incluye los datos descriptivos inmutables necesarios para emitir la instantánea del ticket. Entradas/Ventas conserva esa instantánea al crear la oferta y la copia en cada compra exitosa.
- La disponibilidad pública se consulta directamente en Entradas/Ventas. Es informativa y puede quedar obsoleta; la compra vuelve a validar la versión, el asiento/cupo y el precio autoritativo en la transacción.
- La disponibilidad puede consultarse una vez inicializado el inventario, aunque Eventos todavía no haya confirmado la publicación. En esa fase, Entradas/Ventas responde las consultas de disponibilidad, pero rechaza las compras con `409 SALE_NOT_OPEN`. Las compras se habilitan únicamente cuando Entradas/Ventas procesa la notificación `event.published` correspondiente al `eventId` y `configurationVersion`.
- Al consultar disponibilidad, Entradas/Ventas usa la versión de inventario operativa local y las reglas existentes, incluida la versión anterior si falla una sustitución. Solo si no tiene una versión operativa consulta a Eventos por HTTP interno mediante `GET /api/v1/internal/events/{eventId}/existence`. Eventos verifica únicamente la existencia, independientemente del estado, sin comprobar visibilidad pública, permisos del usuario, publicación ni inventario. El endpoint es de acceso restringido y valida la credencial de servicio compartida existente, sin exigir JWT del usuario final ni identificar individualmente al servicio emisor.
- Un `200` válido con `exists: true` y el `eventId` consultado lleva a `409 INVENTORY_NOT_INITIALIZED`; solo un `404` válido con `EVENT_NOT_FOUND` del endpoint lleva a `404 EVENT_NOT_FOUND`. Timeout, error de conexión, rechazo de credencial o respuesta inesperada o inválida llevan a `503 SERVICE_UNAVAILABLE`, con el mensaje `No se pudo verificar la existencia del evento.` y el `correlationId` de la solicitud original, sin detalles internos ni credenciales. El valor del timeout, los reintentos y los errores internos no acordados quedan pendientes.
- Cada compra pertenece a un evento. En una transacción local de Entradas/Ventas se registra el intento idempotente, se comprueba toda la selección, se simula el pago y, si se aprueba, se actualiza todo el inventario y se crean la compra y sus tickets.
- Para asientos se usa una condición de disponibilidad más una restricción única de venta por asiento. Para zonas se decrementa el cupo con una actualización condicionada a que la cantidad solicitada siga disponible. Una compra con más de un ítem se confirma completa o se rechaza completa; se ordenan los locks por identificador para reducir deadlocks.
- Entradas/Ventas es el árbitro de la apertura y el cierre efectivo de ventas por evento y versión. La compra verifica que las ventas estén abiertas y mantiene protegida esa comprobación hasta confirmar o revertir la transacción. El cierre comprueba atómicamente que no haya ventas y cierra las ventas; si ya hay una venta, lo rechaza. Los mecanismos de concurrencia de PostgreSQL coordinan compras y cierre sin exigir que todas las compras se serialicen entre sí.
- La clave idempotente tiene unicidad por cliente y se guarda con una huella canónica del request y el resultado final. Los reintentos recuperan el resultado antes de reevaluar inventario; un mismo cliente no puede reutilizar la clave con payload diferente.
- El rechazo simulado se decide en servidor y ocurre antes de mutar inventario. Los resultados de disponibilidad y pago rechazado se guardan para idempotencia, pero no crean compras ni tickets.

### Publicación asíncrona

- Crear o actualizar un borrador no contacta a Entradas/Ventas. Al publicar, Eventos incrementa la versión, persiste en una transacción local el estado `PENDIENTE_PUBLICACION` y un comando de outbox, y responde `202 Accepted`.
- Un publicador entrega el comando a una cola durable de RabbitMQ con publisher confirms. Entradas/Ventas procesa por `eventId + versionConfiguracion` y responde con resultado de inventario por mensajería; Eventos cambia a `PUBLICADO` solo al recibir éxito.
- Tras procesar el resultado exitoso de inicialización y cambiar el evento a `PUBLICADO`, Eventos publica la notificación `event.published` para el `eventId` y `configurationVersion` correspondientes. Entradas/Ventas la procesa para habilitar las compras de esa versión. La inicialización del inventario y la habilitación de ventas son, por lo tanto, momentos distintos.
- Las entregas son al menos una vez. Duplicados se reconocen por versión y se responde con el resultado ya persistido. Se aplican tres reintentos automáticos con espera creciente; al agotarlos, Eventos persiste `ERROR_PUBLICACION` y la copia del último comando a enviar a la DLQ en una misma transacción local. El envío a DLQ requiere publisher confirm y enrutamiento; si alguno falta, la copia permanece en outbox y se reenvía con los mismos datos, sin reprocesar automáticamente la inicialización.
- Un reintento manual desde `ERROR_PUBLICACION` por fallos transitorios agotados genera un nuevo ID de intento, pero conserva evento y versión. Un `REJECTED` permanente no permite reintentar la misma versión: requiere volver a `BORRADOR`, corregir y publicar una versión nueva. Una corrección devuelve el evento a `BORRADOR`; al republicar se crea una nueva versión. Un evento publicado puede volver a borrador solo antes de cualquier venta.
- Para despublicar, Eventos valida permisos y estado y solicita a Entradas/Ventas el cierre de ventas mediante `POST /api/v1/internal/events/{eventId}/sales-close`, enviando los headers `Authorization: Bearer <JWT>` y `X-Service-Token: <credencial-de-servicio>`, junto con `configurationVersion`. El timeout inicial es de cinco segundos y no se realizan reintentos automáticos. Solo tras confirmar el cierre pasa a `BORRADOR`; si el cierre se rechaza porque existe una venta, conserva `PUBLICADO`. Si una compra y el cierre compiten, gana una sola de las dos operaciones. Un timeout o error técnico deja el resultado incierto: no se interpreta automáticamente como rechazo. El MVP no incorpora intención pendiente ni recuperación automática ante reinicios; puede haber una discrepancia temporal entre el estado de Eventos y el cierre efectivo.
- El endpoint de publicación es idempotente por evento/versión: repetir durante publicación pendiente o después de éxito devuelve el estado existente y no agrega otra entrada a la outbox.
- El organizador y el Administrador consultan el estado mediante GET; no se usan WebSockets. Se deriva `FINALIZADO` al alcanzar la hora local de inicio y Entradas/Ventas rechaza nuevas compras a partir de ese momento.

### Bitácora durable y centralización

- Cada servicio aplica un filtro HTTP antes de autenticación. Al recibir una solicitud genera un ID de correlación y persiste `INICIADA` junto con un evento en su outbox local antes de continuar.
- Si falla la escritura local inicial, el servicio publica ese inicio directamente a RabbitMQ y espera publisher confirm. Solo si falla también el fallback responde `503` sin procesar autenticación ni negocio.
- Al completar la solicitud se guarda el resultado de autenticación, código HTTP y duración con el mismo ID y se replica el cierre mediante outbox. Si falla la persistencia local del cierre, independientemente de cómo se registró el inicio, se publica directamente a RabbitMQ un evento `CIERRE` con el mismo ID y se espera publisher confirm. Si tampoco se confirma, se registra el error operativo y la respuesta funcional no cambia; si el cierre no llega a Bitácora, el inicio queda identificable como incompleto. La falta de confirmación no demuestra que RabbitMQ no haya recibido el mensaje.
- Entradas que no reciben cierre permanecen identificables por correlación y se muestran como incompletas tras un umbral holgadamente mayor que el máximo de timeout HTTP y el procesamiento legítimo. No se infiere que una operación de negocio haya fallado únicamente por faltar el cierre.
- El consumidor de Bitácora confirma mensajes solo después de persistirlos, deduplica por ID de correlación y tipo de evento y asocia inicio y cierre aun si llegan fuera de orden. Después de persistir, publica un ACK de aplicación con el servicio emisor, el ID de correlación y el tipo de evento en una cola durable de confirmaciones de ese servicio. Los productores mantienen sus eventos de outbox pendientes hasta procesar el ACK; si se pierde, reintentan y Bitácora vuelve a emitirlo para el duplicado ya persistido. Publisher confirm acredita la aceptación por RabbitMQ, no la persistencia central; los fallos no se descartan silenciosamente.
- La bitácora guarda método, ruta sin query sensible, servicio, usuario/rol si existe, resultado de autenticación, estado HTTP, duración y correlación; no almacena cuerpos, contraseñas ni tokens. La consulta del Administrador es paginada y de solo lectura.
- Durante el proyecto académico, los registros no se editan ni eliminan manualmente y no se purgan automáticamente. La retención de producción queda fuera del alcance.

### Persistencia, despliegue y verificación

- Las bases de los servicios se inicializan y evolucionan con migraciones versionadas; Hibernate valida el esquema y no lo modifica automáticamente en entornos compartidos.
- Docker Compose levanta la instancia PostgreSQL, RabbitMQ y servicios. Las credenciales y llaves se proveen por entorno, con un archivo de ejemplo sin secretos reales; el bootstrap del Administrador falla de forma explícita si falta su configuración y aún no existe uno.
- CI ejecuta pruebas unitarias, HTTP e integración con PostgreSQL y RabbitMQ reales en un entorno limpio. Las pruebas de carreras verifican exclusión de asiento, límite de zona y competencia entre compra y despublicación, no solo resultados secuenciales.

## Risks / Trade-offs

- **JWT conserva roles hasta 30 minutos tras una revocación** → el vencimiento corto limita la ventana; no se agrega revocación distribuida.
- **RabbitMQ puede entregar duplicados o estar temporalmente caído** → outbox, mensajes durables, publisher confirms, deduplicación, reintentos acotados y DLQ; la outbox permanece como evidencia pendiente.
- **La escritura local de auditoría puede impedir iniciar operaciones si también cae RabbitMQ** → es el trade-off acordado para no iniciar trabajo sin evidencia durable; devuelve `503` solo antes del procesamiento.
- **Una solicitud puede quedar `INICIADA` tras una caída del proceso** → correlación y umbral conservador permiten identificarla como incompleta sin cambiar retrospectivamente el resultado funcional.
- **Los inventarios pueden configurarse con datos inválidos** → validación de borrador antes de publicar; los errores permanentes no se reintentan indefinidamente y son visibles para el organizador y administrador.
- **Una topología con varios servicios y broker agrega operación** → mantener solo los servicios necesarios para las responsabilidades acordadas y proveer un único entorno Compose reproducible.

## Migration Plan

No hay datos ni servicios existentes que migrar. La primera implementación se levanta desde cero con Docker Compose, crea esquemas mediante migraciones y carga datos demo idempotentes. CI usa un entorno limpio. Para revertir una versión académica se detienen los servicios y se recrean las bases desde cero; no se pretende preservar datos de producción.

## Open Questions

Los contratos de referencia para la Etapa I se documentan en `contratos-v2.md`. Queda pendiente acordar y documentar los nombres del exchange, cola, routing key y binding de la DLQ de inicialización, así como los exchanges, colas, routing keys y bindings de los eventos de auditoría y de los ACK por servicio. La topología de publicación, resultados y publicación efectiva ya está documentada. Estos acuerdos deben quedar definidos antes de implementar los productores y consumidores que los utilicen.
