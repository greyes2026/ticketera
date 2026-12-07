# Design

## Context

La Primera Entrega se implementa como cuatro microservicios independientes: Identidad y Acceso, Eventos, Inventario y compras, y Bitácora. Cada microservicio conserva su propia base de datos y participa únicamente en las comunicaciones REST y RabbitMQ que le corresponden, según los contratos definidos en `contratos-v2.md`.

## Goals / Non-Goals

**Goals:**
- Implementar los flujos core de Identidad y Acceso, Eventos, Inventario y compras, y Bitácora.
- Mantener consistencia local mediante transacciones y outbox donde lo exige el contrato.
- Preservar idempotencia, correlación y resultados históricos acordados.

**Non-Goals:**
- Devoluciones, colas masivas, recomendaciones, búsqueda avanzada, cache o stress test.
- Añadir estados, endpoints o transición automática para `FINALIZADO` en Etapa I.

## Decisions

### Separación por microservicio
Cada dominio conserva su información local y no comparte tablas. La comunicación se limita a JWT, HTTP interno con credencial de servicio y mensajería RabbitMQ según los contratos.

### Identidad y autorización
Identidad emite JWT RS256 con `sub`, `roles` y vencimiento. Los servicios protegidos cargan la clave pública al iniciar y validan localmente.

### Aprovisionamiento del Administrador inicial

El aprovisionamiento se ejecuta automáticamente durante el inicio del microservicio Identidad.

- **Configuración requerida:**
  - `INITIAL_ADMIN_EMAIL`: correo electrónico del Administrador inicial.
  - `INITIAL_ADMIN_PASSWORD`: contraseña inicial del Administrador.
- Si ya existe un usuario con rol `ADMINISTRADOR`, el aprovisionamiento se omite sin modificar cuentas existentes.
- Si no existe un Administrador, se validan ambas variables. Si la configuración requerida falta o es inválida, el inicio de Identidad falla claramente.
- Si `INITIAL_ADMIN_EMAIL` corresponde a una cuenta existente sin rol `ADMINISTRADOR`, el aprovisionamiento no modifica esa cuenta ni le asigna privilegios. Identidad informa claramente el conflicto de configuración y no completa su inicio.
- Si el correo configurado no corresponde a una cuenta existente, se crea la cuenta.
- Identidad genera el `userId` y asigna exclusivamente el rol `ADMINISTRADOR`.
- El correo y la contraseña se procesan aplicando las reglas de validación y normalización acordadas para registro y login.
- La contraseña se almacena únicamente mediante su hash seguro.
- Las credenciales se configuran fuera del repositorio y no se incluyen en registros ni logs.
- El proceso es idempotente y no requiere un endpoint específico.

### Búsqueda administrativa de clientes (Identidad y Acceso)
- Exponer `GET /api/v1/users?email={email}`, protegido por autenticación y rol administrativo.
- Buscar por coincidencia exacta de email y devolver únicamente usuarios con rol `CLIENTE`.
- No implementar listados generales ni búsquedas parciales.
- La respuesta no debe incluir contraseñas ni hashes.

### Publicación de eventos (Eventos)
Eventos gestiona la versión, el intento, la correlación lógica y los reintentos. Inventario y compras aplica la inicialización íntegra y devuelve resultados históricos o permanentes según corresponda.

Para la publicación hacia RabbitMQ:
- Utilizar publisher confirms para verificar la aceptación del mensaje por el broker.
- Verificar también el enrutamiento mediante `mandatory` y gestionar los mensajes devueltos (*returned messages*), ya que un publisher confirm por sí solo no garantiza que el mensaje haya llegado a una cola.

### Despublicación y concurrencia local (Eventos)

La coordinación entre Eventos e Inventario y compras durante la despublicación SHALL respetar el mecanismo definido en `contratos-v2.md`.

La protección de las escrituras concurrentes locales sobre el estado del evento SHALL delegarse a la implementación JPA. Podrá utilizarse control optimista mediante `@Version` u otro mecanismo adecuado, siempre que se preserve el comportamiento contractual.

No se incorpora un estado transitorio ni un mecanismo adicional de coordinación entre servicios.

### Modelo de compras, tickets e inventario (Inventario y compras)

Inventario y compras SHALL persistir las compras confirmadas y los tickets emitidos en su base local, conservando las instantáneas históricas de cada ticket y resguardando las reglas de integridad y disponibilidad del inventario.

- **Compras y tickets:**
  - Registrar cada compra confirmada vinculada al cliente autenticado (`sub` del JWT), al evento, a la `configurationVersion` operativa utilizada, a la fecha de compra (`purchasedAt`) y al importe total (`totalPaid`), calculado como la suma de los `pricePaid` de los tickets emitidos, con precisión decimal exacta.
  - Asociar los tickets emitidos a su compra conservando sus instantáneas históricas (`eventName`, `eventDateTime`, `location`, `zoneId`, `pricePaid` y `seatNumber` únicamente en tickets numerados), de modo que ediciones descriptivas posteriores o cambios de oferta no alteren los datos de tickets ya emitidos.

- **Condiciones de venta y descuento íntegro:**
  - Conservar en el modelo local los datos necesarios para validar que las ventas estén habilitadas (tras procesar `event.published`), que el evento no haya comenzado (`now < startsAt`, independientemente de la instantánea `eventDateTime` del ticket), que la `configurationVersion` coincida con la versión operativa vigente y que las ventas no estén cerradas.
  - Descontar íntegramente los asientos numerados o las cantidades de zonas no numeradas dentro de una transacción local, sin dejar compras, tickets ni descuentos parciales ante rechazos funcionales o fallos de procesamiento.

### Notificación de publicación efectiva (Inventario y compras)

`SalesAmqpConfiguration` ya declara el exchange directo `ticketera.publication` y la cola y el binding del comando de inicialización. No declara actualmente `sales.event.published` ni su binding; se incorporarán esa cola y su binding con la routing key `event.published` en el exchange existente. `InitializationCommandListener` existe y procesa comandos de inicialización, pero no consume notificaciones `event.published`; se incorporará un consumidor dedicado para esta notificación. El consumidor deserializará el payload contractual (`eventId`, `configurationVersion`) y delegará el procesamiento en una operación de servicio, sin lógica de negocio en el listener. Esa operación de habilitación es nueva; no se atribuye a un método existente.

`InventoryConfiguration` ya representa cada versión mediante `eventId` y `configurationVersion`, y conserva `salesEnabled` y `closed`. La inicialización crea la configuración con ventas deshabilitadas y no cerrada. La operación nueva usará esta entidad y la persistencia local para habilitar la versión correspondiente, sin alterar zonas, asientos ni disponibilidad.

- **Comparación de versión:** comparar la versión recibida con la versión máxima local del evento, usando el mecanismo existente de consulta de versión vigente. Solo habilitar si existe la configuración correspondiente y la versión recibida coincide con la vigente. Si es inferior, ignorar la notificación para efectos de habilitación; una versión inexistente o que no sea la vigente tampoco se habilita.
- **Reconocimiento e idempotencia:** una notificación cuya versión sea inferior a la vigente se reconoce exitosamente, porque no requiere modificación, y no altera configuraciones ni inventario. Una notificación duplicada para una versión ya habilitada también se reconoce exitosamente como no-op, sin modificar configuraciones ni inventario.
- **Errores técnicos:** si un error técnico impide procesar la notificación, no se confirmará como procesada exitosamente; se permitirá que opere la política de reintentos configurada. No se incorporarán estados de dominio ni mecanismos de reintentos adicionales.
- **Bloqueo y concurrencia:** la operación nueva de habilitación utilizará el mismo mecanismo de bloqueo pesimista de `InventoryConfiguration` que ya utilizan `PurchaseService` y `SalesCloseService.closeSales()`. Dentro de una única transacción y mientras mantiene ese bloqueo, verificará la versión vigente, comprobará `closed` y modificará `salesEnabled` solo si la versión recibida es la vigente y `closed = false`. Si `closed = true`, finalizará sin modificar `salesEnabled`. Como habilitación y cierre se serializan sobre la misma configuración, si habilitación bloquea primero puede habilitar y el cierre posterior cerrará las ventas; si el cierre bloquea primero, la habilitación posterior detectará el cierre y no cambiará la configuración. Ningún orden permite reabrir ventas. Se conserva la coordinación existente de compras sobre la configuración bloqueada.
- **Validación de compra:** `PurchaseService.processPurchase()` ya realiza la validación estructural de `validatePurchaseRequest()` antes de reservar la clave idempotente. Después de reservar la operación, `executePurchaseInTransaction()` comprueba la versión vigente, toma el bloqueo de la configuración y valida `salesEnabled` y `closed` dentro de la transacción. Se conservará este orden: una versión solicitada que no coincide con la vigente se rechaza con `409 CONFIGURATION_VERSION_MISMATCH`; si la versión coincide pero las ventas no están habilitadas o están cerradas, se rechaza con `409 SALE_NOT_OPEN`. Este rechazo funcional queda registrado para idempotencia según el contrato, y la compra se rechaza antes de comprobar o modificar disponibilidad, crear tickets o descontar inventario.

Así, una notificación solo habilita la versión vigente; una compra y un cierre se coordinan sobre la misma configuración bloqueada; y un cierre confirmado no puede ser revertido por una notificación duplicada o tardía. No se incorporan estados formales nuevos.

### Unicidades, restricciones e índices mínimos (Inventario y compras)

Inventario y compras SHALL preservar las siguientes garantías de integridad:

1. **Compras:** cada compra confirmada SHALL tener una identidad única.
2. **Tickets:** cada ticket emitido SHALL tener una identidad única y pertenecer obligatoriamente a una única compra.
3. **Asientos numerados:** no SHALL permitirse más de un ticket emitido para la combinación `eventId` + `configurationVersion` + `zoneId` + `seatNumber`. La restricción aplica a tickets emitidos/confirmados; las compras rechazadas o fallidas no generan tickets ni modifican el inventario.
4. **Cupos no numerados:** el consumo acumulado de cupos confirmados para `eventId` + `configurationVersion` + `zoneId` SHALL no superar la capacidad habilitada de la zona. La cantidad disponible restante SHALL ser siempre no negativa.
5. **Índices de consulta:** deberán contemplarse índices que den soporte a las consultas habituales: compras por cliente y fecha descendente, tickets de una compra, e inventario y estado de ventas por evento y versión.

No se fijan nombres de tablas o columnas, tipos físicos ni índices concretos. La implementación deberá garantizar estas condiciones mediante las restricciones y mecanismos adecuados.

### Coordinación transaccional y concurrencia (Inventario y compras)

Inventario y compras SHALL garantizar, mediante transacciones locales, la integridad de las operaciones concurrentes que afecten los recursos involucrados:

- **Compra contra compra:** impedir la doble venta de asientos numerados y la sobreventa de cupos no numerados.
- **Compra contra cierre:** si una compra confirma primero, el cierre deberá respetar esa operación; si el cierre confirma primero, las compras posteriores deberán rechazarse.
- **Compra contra inicialización:** impedir que la sustitución de la versión operativa del inventario interfiera con una compra en curso o produzca descuentos sobre una versión incorrecta.

La coordinación SHALL proteger los recursos afectados: evento y versión operativa, zonas o asientos involucrados y estado de ventas.

La implementación JPA/PostgreSQL podrá elegir el mecanismo concreto —bloqueos focalizados sobre registros o filas relevantes, restricciones de integridad, control optimista u otro mecanismo adecuado— siempre que garantice las invariantes acordadas ante operaciones concurrentes.

No se impone el nivel de aislamiento `SERIALIZABLE`, bloqueos globales ni una estrategia física específica.

El resultado SHALL respetar el orden de confirmación de las transacciones en la BD, sin compras parciales, doble venta, sobreventa ni compras posteriores a un cierre confirmado.

### Idempotencia de compras (Inventario y compras)

Inventario y compras SHALL garantizar la idempotencia de las solicitudes de compra mediante los siguientes criterios:

- **Persistencia:** registrar la clave de idempotencia asociada al cliente autenticado, el contenido de la solicitud y el resultado de su procesamiento.

- **Unicidad:** establecer una restricción de unicidad sobre la combinación `clienteId` + `idempotencyKey`, impidiendo que un mismo cliente registre operaciones diferentes con la misma clave.

- **Comparación del contenido y resultado:** ante una clave ya registrada:
  - Si el contenido coincide, devolver el resultado asociado a la operación original.
  - Si el contenido difiere, rechazar la solicitud por conflicto.
  - El resultado persistido deberá contemplar las resoluciones exitosas y los rechazos funcionales deterministas, según el contrato. Los fallos técnicos transitorios no deberán dejar la clave bloqueada permanentemente.

- **Solicitudes simultáneas:** si llegan solicitudes concurrentes con el mismo cliente y clave, solo una podrá iniciar el procesamiento de la compra. Las restantes deberán coordinarse con esa operación y recuperar su resultado cuando esté disponible. La espera deberá ser acotada: ante timeout o fallo de la ejecución original, se devolverá una respuesta controlada o se permitirá un nuevo intento según la política definida, sin generar una segunda compra ni dejar un estado inconsistente.

No se fijan entidades, tablas, columnas ni mecanismos físicos específicos para implementar estas garantías, estrategia transaccional, bloqueos ni tecnología concreta de coordinación y espera. Esos detalles quedan para la implementación JPA/PostgreSQL.

### Persistencia e inicialización del inventario (Inventario y compras)

Inventario y compras SHALL persistir el inventario y las zonas/ofertas asociadas al evento y su versión operativa, junto con el registro de inicializaciones (`eventId` + `configurationVersion`), los intentos (`attemptId` y `retryNumber`) y sus resultados históricos.

- **Identidad, unicidad y garantías de datos:**
  - Aplicar restricciones físicas de integridad referencial, unicidad sobre `eventId` + `configurationVersion` para la inicialización y sobre `eventId` + `configurationVersion` + `attemptId` + `retryNumber` para cada procesamiento de comando, obligatoriedad (`NOT NULL`), disponibilidad/capacidad no negativa y precisión decimal exacta para importes/precios.
  - No imponer de antemano tipos físicos específicos (como `UUID` frente a `BIGINT`), entidades de asientos, nombres exactos de tablas o columnas ni el uso universal de `@Version`, delegando esos detalles a la implementación mientras se cumplan las garantías del contrato.
- **Sustitución atómica de versiones y registro local:**
  - Cuando la inicialización corresponda a una nueva versión válida y sin ventas que lo impidan, sustituir íntegramente la versión operativa anterior de forma atómica.
  - Si la inicialización es rechazada o falla en su validación o procesamiento, conservar intacta la versión operativa anterior sin sustituciones parciales.
  - Persistir el resultado del procesamiento y el mensaje de respuesta en el outbox dentro de la misma transacción local que los cambios de inventario, respetando las reglas de RabbitMQ y reintentos definidas en el contrato y en `PARC-002`.
- **Idempotencia y coordinación transaccional:**
  - Ante la reentrega de un comando con la misma combinación `eventId` + `configurationVersion` + `attemptId` + `retryNumber`, recuperar el resultado registrado sin repetir la mutación del inventario.
  - Ante un nuevo intento sobre una combinación `eventId` + `configurationVersion` ya inicializada exitosamente, devolver el resultado histórico correspondiente sin reejecutar la mutación; no tratar un error transitorio como resultado definitivo que bloquee nuevos intentos según la política acordada.
  - Mantener la coordinación con compras y cierre regida por el orden de confirmación de las transacciones locales y las reglas del contrato, sin introducir bloqueos globales ni redefinir aquí sus secuencias específicas.

### Verificación interna de existencia del evento (Inventario y compras)

Cuando Inventario y compras necesite verificar la existencia de un evento porque no dispone de una versión operativa local del inventario, SHALL realizar una única llamada HTTP interna a Eventos por cada solicitud del cliente, sin reintentos automáticos.

- El timeout de la llamada SHALL ser configurable y tendrá `2s` como valor inicial. Esta configuración es independiente del timeout utilizado para la despublicación.
- Un timeout, error de red o conexión, respuesta HTTP `401` o `403` por rechazo de `X-Service-Token`, respuesta HTTP `5xx` o payload malformado o inesperado SHALL tratarse como fallo de verificación y producir `503 SERVICE_UNAVAILABLE`.
- Estos fallos no SHALL interpretarse como confirmación de inexistencia ni convertirse en `404` o `409`.
- Una nueva solicitud del cliente podrá iniciar una nueva verificación.

### Emisión y registro de auditoría (Bitácora)
- Los servicios emisores mantienen el flujo normal de auditoría mediante persistencia en su outbox local y publicación desacoplada hacia RabbitMQ.
- Si falla la persistencia local del outbox:
  - Para `INICIADA`, el servicio emisor intenta la publicación directa a RabbitMQ y espera publisher confirm. Si también falla, responde `503` sin ejecutar la autenticación ni la lógica de negocio.
  - Para `CIERRE`, el servicio emisor intenta la publicación directa a RabbitMQ. Si también falla, informa el error operativo y conserva la respuesta funcional.
- Bitácora consume los mensajes, deduplica por correlación y tipo de evento, persiste centralmente y responde con ACK después de la persistencia.
- Simplificar casuísticas secundarias de auditoría para la primera entrega, preservando el registro del camino feliz.

### Decisiones cerradas del alcance
- No se implementa transición ni endpoint para `FINALIZADO`; solo se conserva su tratamiento definido en contratos.
- El disparador determinista del pago rechazado es una decisión interna de prueba de Inventario y compras, no una ambigüedad de alcance.
- La publicación de eventos de auditoría usa la conexión estándar al broker acordada; no se agrega autenticación extra a nivel de mensaje.

### Entorno y pruebas de integración del MVP

**Entorno de ejecución:**
- Durante el desarrollo, cada integrante trabaja con sus microservicios en su propio equipo y entorno local.
- Docker Compose administra únicamente la infraestructura: PostgreSQL y RabbitMQ.
- Los microservicios Spring Boot se ejecutan directamente desde sus respectivos proyectos en Fedora, fuera de contenedores.
- Cuando estén disponibles las cuatro implementaciones, se incorporarán al entorno de integración para verificar el flujo completo.

**Provisión de PostgreSQL:**
- Se utilizará una instancia PostgreSQL con cuatro bases independientes, una por microservicio.
- Cada microservicio tendrá acceso exclusivo a su propia base. No podrá consultar ni modificar directamente los datos de otro servicio.
- La provisión de las bases deberá ser reproducible y los esquemas se aplicarán mediante migraciones versionadas de cada servicio.
- El entorno deberá permitir restablecer un estado limpio para repetir las pruebas de integración.

**Provisión de RabbitMQ:**
- Se utilizará una única instancia RabbitMQ compartida por los servicios que participan en la comunicación asíncrona.
- Los exchanges, colas y bindings deberán respetar la topología definida en `contratos-v2.md` y estar disponibles de manera reproducible.
- La configuración del broker y sus conexiones deberá parametrizarse por entorno, manteniendo el aislamiento de las pruebas.

**Datos y credenciales de prueba:**
- Las pruebas utilizarán datos iniciales conocidos y controlados, suficientes para ejecutar el flujo completo.
- Se utilizarán cuentas y credenciales exclusivas para pruebas, sin recurrir a datos o credenciales reales de producción.
- Los datos y credenciales deberán poder reproducirse en los entornos de ambos integrantes y restablecerse para repetir las pruebas.
- Las credenciales y parámetros de conexión se mantendrán fuera del código fuente y se configurarán por entorno.

**Incorporación de los servicios:**
- Las implementaciones de Identidad y Acceso y Bitácora serán desarrolladas por Cristian y publicadas en sus respectivas ramas del repositorio GitHub.
- Para la integración, se incorporarán esas implementaciones al clon de trabajo mediante el flujo Git acordado.
- La incorporación deberá preservar las implementaciones de cada servicio. Los ajustes necesarios para la integración se limitarán a su configuración y conexión con el entorno.
- Una vez disponibles los cuatro servicios, se verificará el flujo integral definido para la Primera Entrega, incluida la auditoría correlacionada y la persistencia central.

### Criterios operativos de las pruebas de integración (5.2)

**Criterios comunes:**
- Las pruebas unitarias se ejecutarán sin depender de infraestructura externa.
- Las pruebas de integración utilizarán PostgreSQL y RabbitMQ reales cuando corresponda, provistos mediante Docker Compose según lo definido para el entorno de integración.
- Antes de ejecutar las pruebas de integración, se comprobará que los servicios de infraestructura requeridos estén disponibles y acepten conexiones. Si alguno no está disponible, las pruebas no comenzarán y el problema se identificará como un fallo de infraestructura, no como un fallo funcional del microservicio.
- Las pruebas utilizarán datos controlados y reproducibles, con posibilidad de restablecer el estado inicial para repetir las ejecuciones.

**Pruebas de integración focalizadas durante el desarrollo:**
- Cada integrante ejecutará las pruebas de integración de los microservicios bajo su responsabilidad en su propio entorno local.
- Se levantarán únicamente los servicios y dependencias necesarios para cada prueba, sin exigir que estén disponibles las cuatro implementaciones.
- Se utilizará PostgreSQL, RabbitMQ o ambos según las dependencias que requiera el escenario probado.

**Pruebas de integración multi-servicio:**
- Cuando estén disponibles las cuatro implementaciones, se ejecutarán pruebas de integración para verificar el flujo completo de la ticketera.
- Estas pruebas requerirán los cuatro microservicios activos (Identidad y Acceso, Eventos, Inventario y compras y Bitácora), las cuatro bases de datos independientes y la instancia compartida de RabbitMQ.

**Configuración de los escenarios:**
- La configuración de conexiones, dependencias y parámetros de prueba se mantendrá externa al código fuente y parametrizada por entorno.
- Los valores de configuración podrán diferenciarse según se ejecuten pruebas focalizadas o pruebas multi-servicio, preservando los mismos criterios operativos comunes.

## Risks / Trade-offs

- [Publicación y timeout inciertos] → La transición y el reintento deben distinguir confirmación del broker de procesamiento persistido.
- [Inconsistencia cerrada entre Eventos e Inventario y compras] → Las solicitudes explícitas posteriores permiten recuperar la despublicación; no se agregan reintentos automáticos.
- [Fallo posterior de auditoría] → La operación de negocio conserva su respuesta funcional y el cierre puede quedar identificable como incompleto.

### Actualización de la descripción del evento (Eventos)

La actualización de la descripción mediante `PATCH /api/v1/events/{eventId}/description` SHALL realizarse de forma focalizada sobre el atributo `description`.

La implementación SHALL evitar persistir entidades completas con valores potencialmente obsoletos que puedan sobrescribir modificaciones concurrentes de otros atributos, como el estado del evento o su oferta.

El control optimista mediante `@Version`, si se utiliza, complementa esta protección detectando colisiones sobre la misma versión de la entidad. No se considera un mecanismo que garantice la detección de cambios en otras entidades o agregados con ciclos de versión independientes.
