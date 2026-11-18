# Exploración de Etapa I

Este documento registra lo conversado sobre el MVP académico de la ticketera. No es una propuesta OpenSpec ni una especificación final. Distingue decisiones acordadas, supuestos provisionales y temas pendientes; no implica que se hayan implementado.

## Criterio de alcance

- Etapa I es el alcance inmediato. Las etapas II y III sirven como contexto, sin adelantar sus funcionalidades al MVP.
- La implementación debe ser sencilla y defendible, pero no puede comprometer la integridad del inventario, la concurrencia ni la idempotencia de las compras.
- El sistema debe servir a distintos tipos de eventos; no se limita a un dominio específico.
- La cátedra pide backend, APIs, autenticación, compra de entradas, mockups y pruebas.

## Criterios de éxito de Etapa I

- Los flujos principales funcionan: Event Owner administra sus propios eventos, el Administrador puede intervenir globalmente según sus permisos, el público descubre eventos publicados y los clientes compran y consultan sus tickets.
- La integridad de las ventas se mantiene ante concurrencia y reintentos: no se venden dos veces las mismas entradas ni se supera el cupo disponible.

## Decisiones acordadas

### Arquitectura y tecnología

- La solución usará microservicios.
- Backend: Java 21, Spring Boot y Hibernate. Base relacional: PostgreSQL.
- Los servicios serán dueños de sus datos y no compartirán tablas. Se acepta usar una misma instancia de PostgreSQL con bases lógicas separadas para reducir infraestructura.
- Se consideran los servicios de Identidad, Eventos y Entradas/Ventas, además de la centralización de Bitácora. El detalle de sus límites queda sujeto a diseño posterior.
- Las APIs REST de los servicios serán independientes y cada servicio validará localmente los JWT. No se implementará un API Gateway dedicado; un proxy liviano es opcional.
- Todas las APIs usarán el prefijo común `/api/v1` en la base URL propia de cada servicio.
- La comunicación síncrona por HTTP se reserva para las operaciones que necesitan respuesta inmediata.
- Docker Compose será el entorno canónico para levantar PostgreSQL, RabbitMQ y los servicios. CI debe ejecutar pruebas en un entorno limpio con PostgreSQL y RabbitMQ reales.
- Las credenciales de demostración se proveen por configuración del entorno; no se incorporan credenciales fijas al código.

### Usuarios, acceso y eventos

- Hay tres roles: Administrador, Event Owner y Cliente. Organizador no es un cuarto rol; el Event Owner organiza y publica sus propios eventos.
- El Administrador puede gestionar todos los eventos; cada Event Owner gestiona únicamente los propios.
- El administrador opera la plataforma de forma global: puede consultar todos los eventos y sus estados, modificar datos descriptivos permitidos, reintentar publicaciones fallidas y despublicar eventos sin ventas. El Event Owner opera sus propios eventos.
- El Administrador puede asignar el rol `EVENT_OWNER` a un cliente ya registrado. Los clientes pueden registrarse por sí mismos.
- Cualquier persona puede navegar eventos publicados sin autenticarse; para comprar debe autenticarse como cliente.
- Al publicar, el evento queda visible sin aprobación adicional del Administrador, una vez que su inventario está configurado correctamente.
- El Event Owner puede despublicar sus propios eventos y el Administrador puede despublicar cualquiera, pero solo antes de la primera venta. Despublicar bloquea nuevas compras y oculta el evento, sin equivaler a cancelarlo.
- Una vez vendida al menos una entrada, no se puede ocultar ni despublicar el evento. Ante un problema grave se requiere un proceso formal de cancelación, fuera de Etapa I; no se invalida el acceso del comprador a la información de su entrada.
- Un evento puede combinar entradas numeradas y entradas generales por zona.
- Los asientos numerados son entradas individuales identificadas por sector, fila y número; no se construye un mapa gráfico del lugar. Las entradas generales se modelan como zonas con cupo limitado.
- Cada sector numerado y cada zona general tiene un precio fijo; no se configura un precio distinto por asiento individual.
- Después de la primera venta, solo se puede modificar la descripción. Para Event Owner y Administrador quedan congelados el título, categoría, participantes, fecha, horario, ubicación, precios y configuración del inventario.
- No se impone un máximo comercial de entradas por compra en Etapa I; la compra está limitada por la disponibilidad y por límites técnicos razonables de la solicitud.
- El conjunto inicial incluirá al menos 20 eventos variados de conciertos, teatro, deportes y festivales, con diversidad de categorías, participantes y ubicaciones.
- `tipoEvento` se modela separado de la categoría, para no mezclar los criterios distintos mencionados en la consigna. Los tipos iniciales son concierto, teatro, deporte y festival.
- Cada evento tendrá una categoría principal de un catálogo controlado, distinta del tipo de evento, y podrá tener varios participantes reutilizables dentro del servicio Eventos. El Event Owner puede seleccionar participantes existentes o crear nuevos; se controlan duplicados por nombre normalizado.
- La ubicación se representa con nombre del lugar, ciudad y país. El MVP asume que todos los eventos ocurren en Argentina, los precios son ARS y los horarios se interpretan en la hora local de la ubicación, sin soporte para zonas horarias internacionales.
- El listado inicial contiene eventos publicados y se ordena por fecha próxima. Los filtros múltiples y la relevancia se dejan para Etapa III.
- Las ventas abren al publicarse el evento y se detienen al llegar su fecha y hora de inicio. Los eventos pasados salen del listado público de venta, pero sus tickets siguen accesibles en el historial del comprador.
- `FINALIZADO` es un estado derivado al llegar la fecha y hora de inicio; no requiere una tarea programada ni equivale a cancelación.
- El Event Owner no tendrá un panel de ventas, ingresos o métricas en Etapa I; podrá consultar el estado de publicación de sus eventos.

### Identidad y autenticación

- Identidad será un microservicio de Etapa I, responsable de usuarios, roles e inicio de sesión.
- La autenticación será stateless mediante JWT. Los servicios validan los tokens localmente, sin consultar Identidad en cada solicitud ni mantener sesiones o un mecanismo de revocación en servidor.
- Los tokens de acceso duran 30 minutos. Si se cambia un rol, el cambio se aplica cuando vence el token vigente.
- Los roles son acumulables: el registro asigna `CLIENTE`, y un administrador puede agregar `EVENT_OWNER`; los JWT contienen la lista de roles.
- `ADMINISTRADOR` se asigna solo mediante el aprovisionamiento inicial por variables de entorno, no desde la gestión habitual de usuarios.
- El registro de clientes usa correo único normalizado y contraseña protegida con BCrypt. No incluye verificación por correo ni recuperación de contraseña en Etapa I.
- La cuenta inicial de Administrador se aprovisiona desde variables de entorno. El proceso de arranque es idempotente: si ya existe un administrador, no lo sobrescribe; si no existe y faltan las variables requeridas, Identidad falla con un error claro.

### Contratos REST explorados

- Identidad ofrece `POST /api/v1/auth/register` y `POST /api/v1/auth/login`. El registro crea la cuenta; el inicio de sesión separado devuelve un JWT Bearer con expiración y roles.
- El Administrador puede buscar un cliente registrado y asignar o revocar `EVENT_OWNER` con operaciones idempotentes como `PUT /api/v1/admin/users/{id}/roles/EVENT_OWNER` y `DELETE` sobre la misma ruta. El endpoint no permite otorgar `ADMINISTRADOR`.
- Eventos expone `GET /api/v1/events` y `GET /api/v1/events/{id}` con visibilidad por rol: el público y Cliente ven eventos publicados, futuros y aún no iniciados; Event Owner ve además sus propios borradores y errores; Administrador puede consultar todos los eventos y estados.
- `POST /api/v1/events` crea el evento y la oferta como un único recurso en `BORRADOR`; el propietario se deriva del JWT y el servidor asigna ID, estado y versión. `PUT /api/v1/events/{id}` actualiza el recurso completo mientras esté en borrador. Después de la primera venta, `PATCH /api/v1/events/{id}` permite modificar solo la descripción; otros cambios se rechazan con `409 Conflict`.
- La oferta del evento es una lista de sectores o zonas con tipo, nombre y precio ARS. Los sectores numerados enumeran asientos identificados por sector/fila/número; las zonas generales tienen cupo. Un evento puede combinar ambas modalidades.
- `POST /api/v1/events/{id}/publish` toma los datos guardados, incrementa `versionConfiguracion`, persiste estado y comando en la outbox, y responde `202 Accepted` con evento, versión y estado. Si ya hay publicación pendiente o exitosa para esa versión, la repetición devuelve el resultado existente, sin incrementar versión ni duplicar el comando.
- Event Owner o Administrador consultan el estado con `GET /api/v1/events/{id}`. `POST /api/v1/events/{id}/publish/retry` permite un nuevo intento desde `ERROR_PUBLICACION`, conservando la versión y usando un ID de intento nuevo; si ya está pendiente, devuelve el intento existente sin duplicar la outbox.
- `POST /api/v1/events/{id}/unpublish` vuelve el evento a `BORRADOR` solo si aún no tiene ventas; de lo contrario, responde `409 Conflict`.
- Entradas/Ventas expone `GET /api/v1/events/{eventId}/availability` sin autenticación para eventos publicados que aún no comenzaron. La respuesta muestra precios y disponibilidad actuales, que son informativos y se vuelven a validar al comprar.
- `POST /api/v1/purchases` requiere autenticación de Cliente y encabezado `Idempotency-Key`; el cuerpo identifica un único evento y contiene IDs de asientos o IDs de zona con cantidades, nunca precios. La clave es única por cliente y se asocia a una huella de la solicitud. El éxito responde `201 Created` con ID de compra, total calculado y tickets.
- Si falta disponibilidad, `POST /api/v1/purchases` rechaza la compra completa con `409 Conflict`, sin modificación parcial del inventario, e informa los ítems en conflicto. El pago simulado rechazado responde `422 Unprocessable Content`; ambos resultados se persisten para idempotencia.
- El cliente autenticado puede consultar solo sus propias compras y tickets. Entradas/Ventas conserva en el ticket una instantánea histórica del nombre del evento, fecha, ubicación, asiento/zona y precio pagado, sin convertirse en fuente de verdad descriptiva ni inventario. No se requiere una API de carrito.
- Bitácora expone `GET /api/v1/audit-logs`, exclusivo de Administrador, paginado y filtrable por intervalo de tiempo, servicio, código HTTP, usuario e ID de correlación.

### Entradas, compras e idempotencia

- El servicio Entradas/Ventas es dueño de la disponibilidad, las ventas y el flujo de compra. El pago es simulado dentro de este servicio; no habrá un microservicio de Pagos ni un proveedor real en Etapa I.
- No se reservan entradas antes de confirmar la compra. La operación valida disponibilidad y confirma la venta de forma atómica en la base de Entradas/Ventas.
- La concurrencia se resuelve en PostgreSQL con transacciones y restricciones locales: unicidad para asientos numerados y actualización condicional del cupo para zonas. No se requieren locks distribuidos ni transacciones entre servicios para la venta.
- Una compra usa una clave de idempotencia. Repetir la misma clave devuelve el resultado original, tanto si fue exitosa como si terminó en rechazo por falta de disponibilidad o por rechazo del pago. La misma clave con datos diferentes se rechaza; un intento nuevo usa una clave nueva.
- La clave de idempotencia se identifica por cliente y se guarda con una huella de la solicitud. Repetir clave y contenido devuelve el resultado original; reutilizar la clave con contenido distinto produce conflicto.
- Una compra incluye entradas de un solo evento, pero puede combinar asientos y cantidades de distintas zonas. El carrito es temporal del lado cliente; no existe carrito persistido ni reserva previa en el servidor.
- El cliente envía IDs de asientos o zona y cantidades; Entradas/Ventas valida disponibilidad y calcula precio y total con su propia información. No se confía en importes enviados por el cliente.
- Si algún ítem no está disponible, se rechaza toda la compra sin modificar parcialmente el inventario. Se informan los conflictos; el carrito conserva los demás ítems para que el cliente los mantenga, quite el ítem no disponible o seleccione un reemplazo. La selección revisada se vuelve a validar con una nueva clave.
- El pago simulado puede aprobarse o rechazarse. En funcionamiento normal se aprueba por defecto; el rechazo solo se activa en pruebas/desarrollo mediante un dato conocido y controlado por el servidor, no desde una opción del checkout. Un rechazo no debe vender entradas ni alterar el inventario.
- Un rechazo de pago se persiste como resultado del intento idempotente, pero no crea compra ni tickets vendidos. Un nuevo intento usa una clave nueva.
- Una compra exitosa responde `201 Created` con ID de compra, total calculado y tickets emitidos. Cada unidad vendida genera un ticket digital con identificador propio; el cliente autenticado puede consultar sus compras y tickets, y solo los propios. No hay lectura de QR ni control de acceso en Etapa I.
- Las pruebas de concurrencia e integridad deben ejecutarse contra PostgreSQL real, no solo contra una base en memoria.
- Son obligatorias las pruebas de dos compras concurrentes por el mismo asiento (solo una venta), competencia por el último cupo de una zona, reintento con la misma clave (mismo resultado) y rechazo simulado del pago (sin cambios en inventario).
- También son obligatorias las pruebas de autorización por rol y propiedad del evento, despublicación bloqueada después de una venta, fallback de bitácora a RabbitMQ y respuesta `503` sin ejecutar la operación si fallan ambos registros antes de iniciar.
- La estrategia de pruebas incluye unitarias para validaciones y reglas del dominio, integración con PostgreSQL y RabbitMQ reales para compras, permisos, bitácora y publicación, y pruebas HTTP de autenticación y contratos. CI ejecuta las pruebas en un entorno limpio; no se requieren pruebas end-to-end de frontend para mockups.

### Mensajería y publicación

- Se usará RabbitMQ para mensajería asíncrona en Etapa I. Kafka no es necesario para el volumen y el caso de uso del MVP.
- La entrega se considera al menos una vez, no exactamente una vez. Los consumidores deben ser idempotentes, porque RabbitMQ puede volver a entregar mensajes. Se usarán mensajes/colas durables, outbox y reintentos acotados para fallos transitorios.
- La bitácora es obligatoria en Etapa I y el Administrador debe poder consultarla. La centralización será asíncrona; una falla del servicio central no debe bloquear operaciones de negocio.
- Cada solicitud recibe un ID de correlación al inicio. El camino principal registra `INICIADA` en la base local del servicio junto con su evento de outbox, en la misma persistencia local; la outbox se replica asíncronamente a la bitácora central.
- Solo si falla la escritura local inicial se intenta publicar directamente a RabbitMQ con confirmación síncrona. Si fallan ambos mecanismos, se responde `503` antes de procesar autenticación o lógica de negocio. Si el registro de cierre falla después de iniciada la operación, no se altera su resultado funcional.
- Una solicitud que permanece `INICIADA` sin evento de cierre se identifica como incompleta cuando supera un umbral holgadamente mayor que el timeout HTTP máximo, incluyendo margen para el procesamiento legítimo.
- La bitácora registra servicio, ID de correlación, fecha/hora, método, ruta sin parámetros sensibles, usuario y rol cuando existan, resultado de autenticación, código HTTP y duración. No registra cuerpos, contraseñas ni tokens.
- La consulta administrativa muestra primero los registros recientes, con paginación y filtros por intervalo de tiempo, servicio, resultado/código HTTP y usuario; permite buscar por ID de correlación. La bitácora es de solo lectura y se conserva durante el proyecto sin purga automática o borrado manual; la retención de producción queda fuera de Etapa I.
- También habrá un flujo de negocio asíncrono en Etapa I: la configuración del inventario al publicar un evento.
- Mientras el evento está en `BORRADOR`, el Event Owner configura sus datos y toda la oferta de entradas. Eventos conserva los datos descriptivos y la configuración necesaria para gestionar la publicación; Entradas/Ventas es la única fuente de verdad operativa del inventario y no mantiene una copia operativa en Eventos.
- Al publicar, Eventos guarda el comando con la configuración completa en su outbox. RabbitMQ lo entrega a Entradas/Ventas, que crea el inventario idempotentemente y comunica el resultado.
- La máquina de estados es `BORRADOR` → `PENDIENTE_PUBLICACION` → `PUBLICADO`; si se agotan los reintentos, pasa a `ERROR_PUBLICACION`. Eventos solo cambia a `PUBLICADO` tras la confirmación de inventario.
- Desde `ERROR_PUBLICACION` hay dos caminos distintos: reintentar la misma versión conservando su identidad, o volver a `BORRADOR` para corregir y generar una nueva `versionConfiguracion`.
- Un evento publicado sin ventas puede despublicarse y volver a `BORRADOR`; la oferta se edita solo en borrador. Republicar incrementa `versionConfiguracion`. Después de la primera venta se bloquean la despublicación y los cambios de oferta.
- La API de publicación responde `202 Accepted` con el identificador del evento. La interfaz consulta periódicamente el estado; no se usarán WebSockets en el MVP.
- El comando de publicación tiene un máximo de tres reintentos automáticos con espera creciente. Agotados los reintentos, se deriva a una DLQ y la publicación queda fallida. El Event Owner y el Administrador pueden consultar el estado y solicitar un reintento manual.
- Las reentregas automáticas reutilizan el ID del intento. Un reintento manual usa un ID de intento nuevo, conservando el evento y la versión de configuración; Entradas/Ventas identifica la configuración por evento/versión para no duplicar inventario.
- Son obligatorias las pruebas del flujo asíncrono: el evento no se publica antes de confirmar el inventario, un comando duplicado no crea inventario duplicado y los comandos de outbox pendientes se procesan después de recuperar RabbitMQ.
- La cola de admisión para ventas masivas se posterga hasta Etapa III.
- Para la compra, se usa `409 Conflict` ante falta de disponibilidad y `422 Unprocessable Content` ante rechazo del pago. Las respuestas incluyen un código de error estable e ID de correlación; el conflicto identifica los ítems afectados.
- Convención común de errores REST: `400` solicitud inválida, `401` autenticación ausente o inválida, `403` permisos insuficientes, `404` recurso inexistente, `409` conflicto, `422` rechazo del pago simulado y `503` si fallan los registros obligatorios antes de iniciar. Los errores incluyen un código estable e ID de correlación; validaciones pueden incluir detalles por campo.

## Supuestos provisionales

- La interfaz de Etapa I se limitará a mockups navegables de los flujos principales, sin construir un frontend completo conectado a las APIs. Este alcance puede revisarse si aparece una rúbrica más precisa.

## Fuera del alcance de Etapa I

- Recomendaciones personalizadas y caché: Etapa II.
- Devoluciones, cola de venta de alta demanda, búsqueda avanzada y pruebas de estrés: Etapa III.
- Integración con un proveedor de pagos real.
- Kafka, locks distribuidos, transacciones distribuidas y reservas temporales de entradas.
- Frontend completo, salvo que la cátedra o la rúbrica lo exijan expresamente.

## Temas pendientes para retomar

- Completar los esquemas exactos de request/response y los parámetros de consulta a partir de los contratos de alto nivel acordados.
