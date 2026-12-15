# Design

## Context

El alcance y la motivación están en [proposal.md](./proposal.md). La [SSOT](../../ssot-etapa-ii.md) es autoritativa; los contratos verificables están en las specs [event-recommendations](./specs/event-recommendations/spec.md), [sales-inventory](./specs/sales-inventory/spec.md) y [event-catalog-cache](./specs/event-catalog-cache/spec.md). El [contrato batch](./contratos/contrato-interno-categorias-eventos.md) precisa la integración de categorías.

El relevamiento existente identifica `ms-ventas`, `ms-eventos` y sus flujos de compra, publicación e inventario. El endpoint de historial de Ventas **todavía no está implementado**: existe una consulta paginada de compras completas, pero no la proyección ni el recorrido y deduplicación requeridos. `Purchase` mantiene tickets con carga EAGER. Eventos dispone de PostgreSQL, Outbox y publicación mediante RabbitMQ; Redis y el batch de categorías forman parte de esta entrega.

Las definiciones se distinguen como **aprobadas** cuando provienen de la SSOT, el proposal o las specs; **propuestas de implementación** cuando describen opciones todavía sujetas a validación; y **pendientes** cuando requieren definición. Los acuerdos específicos del usuario para este diseño sobre disponibilidad de Redis, códigos de error del batch y caché del catálogo se identifican por separado cuando no figuran en la SSOT ni en las specs.

## Goals / Non-Goals

**Goals:**

- Integrar las fuentes mediante HTTP y preservar la independencia del catálogo y de las compras respecto del recomendador.
- Diseñar los dos endpoints internos nuevos, su seguridad y la selección determinista de recomendaciones.
- Integrar caché del catálogo en su servicio propietario y describir sus garantías, limitaciones y validaciones.

**Non-Goals:**

- Compartir clases o acceder directamente a bases de datos de otros servicios; añadir persistencia, caché propia, mensajería o precálculo al recomendador.
- Introducir preferencias, modificar Identidad o cambiar los flujos existentes de compra, cierre de ventas, publicación e inicialización de inventario.
- Incorporar RAG, chatbot, LLM o reestructurar la taxonomía existente.

## Decisions

### 1. Responsabilidades e integración

**Aprobado por la SSOT y el proposal:** `ms-recomendaciones` será un quinto proyecto Spring Boot independiente, sin estado ni base de datos propia. En cada solicitud obtiene el historial de `ms-ventas`, resuelve sus categorías mediante el batch interno de `ms-eventos` cuando corresponde y consulta los candidatos por la API pública de Eventos. Las integraciones usan contratos HTTP y DTO propios, sin importar clases ni repositorios de los servicios proveedores.

El servicio no participa en el camino obligatorio de navegación o compra. Esta separación preserva la disponibilidad del núcleo; se descartan alojar el motor en Eventos, replicar datos o introducir procesamiento anticipado.

**Aprobado por la SSOT y el proposal:** el entorno local ejecuta el servicio como proceso Java en el puerto `8085`, mediante el script y `.env` existentes. El Compose raíz permanece limitado a PostgreSQL y RabbitMQ. Las URLs, credenciales y timeouts necesarios se integrarán a la configuración local sin reutilizar variables específicas del cierre de ventas de Eventos. Redis 7 se proveerá fuera del Compose raíz conforme a los parámetros operativos de partida del MVP.

**Aprobado por la SSOT, secciones 8.5 y 12:** los clientes HTTP de Recomendaciones usarán `RestClient` con `SimpleClientHttpRequestFactory`. Los timeouts de conexión y lectura serán configurables independientemente por integración; para Eventos ambos tendrán valor predeterminado de 5 segundos. Los valores iniciales para Ventas se indican en los parámetros operativos de partida del MVP. No se reenviará el JWT del cliente a ninguna dependencia: las dos APIs internas usan `X-Service-Token` y el catálogo público se consulta sin JWT de usuario.

### 2. Autenticación y autorización

**Aprobado por la SSOT y las specs:** Recomendaciones valida localmente JWT RS256 en modo `STATELESS`, sin consultar Identidad por petición ni compartir su implementación Java. `jwt.public-key`, alimentada por `JWT_PUBLIC_KEY`, contiene la clave pública RSA PEM X.509 / SubjectPublicKeyInfo de al menos 2048 bits. Una clave ausente o inválida impide el arranque y su material no se registra.

Se validan firma, expiración sin tolerancia, `sub` no vacío y `roles` como array no vacío de roles conocidos y únicos (`CLIENTE`, `EVENT_OWNER`, `ADMINISTRADOR`). JWT ausente o inválido produce `401`; JWT válido sin `CLIENTE`, `403`. El cliente se obtiene exclusivamente de `sub` y no de un identificador proporcionado en la solicitud.

Las rutas internas de historial y categorías se autorizan exclusivamente con `X-Service-Token`: el JWT de usuario no lo sustituye. Los tokens ausentes, vacíos o inválidos se rechazan; la comparación será en tiempo constante mediante `MessageDigest.isEqual` o equivalente. No se registrará ni expondrá el valor del token en logs. La autorización se limita a las rutas nuevas y conserva la seguridad existente de cada servicio.

### 3. Historial nuevo en `ms-ventas`

Se implementará `GET /api/v1/internal/clients/{clientId}/purchased-events`: controlador, servicio y consulta proyectada de `eventId` y `purchasedAt`, filtrada por cliente y ordenada por `purchasedAt DESC`. No se cargarán compras completas ni la colección EAGER de tickets. Una sola página de compras no equivale necesariamente a una página de eventos distintos.

El servicio recorrerá páginas y acumulará identificadores únicos en orden de primera aparición, que corresponde a su compra más reciente, hasta alcanzar `maxEvents` o agotar el historial. No se añadirá un desempate por ID ni un orden contractual secundario para fechas iguales. `maxEvents` es opcional, por defecto `5`, rango `1..20`; valores fuera de rango producen `400` sin corrección silenciosa. La respuesta es `{"eventIds":[...]}`; sin compras, `200` y lista vacía. Un error interno inesperado produce `500`.

**Aprobado por la SSOT y la spec:** la ruta quedará fuera del alcance actual del filtro JWT y tendrá autorización específica por token, con `401` si falta o es inválido incluso ante un JWT válido. La cadena de seguridad debe permitir que esa validación se ejecute sin ampliar el alcance del filtro, manteniendo `POST /api/v1/purchases`, el cierre de ventas y la denegación por defecto de las demás rutas. La integración y su ubicación en la cadena se implementarán y verificarán mediante pruebas, sin asumir que una validación de controlador atraviesa por sí sola la denegación existente.

La proyección y el recorrido se prefieren a cargar las entidades `Purchase` y sus tickets; el método existente que devuelve entidades completas no satisface por sí solo esa restricción.

### 4. Categorías históricas en `ms-eventos`

Se implementará `POST /api/v1/internal/events/categories`, con `Content-Type: application/json`, token interno y cuerpo `{"eventIds":[...]}` de 1 a 20 cadenas no nulas, no vacías y únicas. La consulta del propietario resuelve también eventos históricos, sin filtros por publicación, estado ni fecha. No se usa el catálogo público para inferir categorías históricas.

**Aprobado por la SSOT y el contrato batch:** la respuesta `200` tiene forma `{"categories":[{"eventId":"...","categoryId":"..."}]}` y puede omitir eventos inexistentes o sin categoría resoluble. La omisión de eventos no convierte el lote en error. **Acuerdo del usuario para este diseño:** `401` corresponde a token ausente o inválido; `400`, a JSON o estructura inválidos, lista ausente o vacía, más de 20 IDs, o IDs nulos, vacíos o repetidos. La SSOT y el contrato batch aún dejan sin definir esos códigos para solicitudes inválidas. **Propuesta de implementación sujeta a validación:** reutilizar para el cuerpo de error el DTO `ErrorResponse` existente en Eventos, utilizado por sus controladores, sin definir un formato nuevo.

La seguridad de la nueva ruta no debe alterar los endpoints existentes de Eventos. La autorización mediante JWT de usuario no reemplaza el token de servicio.

### 5. Orquestación y selección de recomendaciones

`GET /api/v1/recommendations` valida `limit` con default `5` y rango `1..20`, respondiendo `400` para valores fuera de rango. El historial de Ventas se valida antes de llamar al batch: debe contener `eventIds` como lista de cero a 20 cadenas no nulas, no vacías y únicas. No se corrigen, descartan, truncan ni reintentan lotes inválidos.

- Historial válido vacío: no invocar el batch; `historyAvailable: true`, sin exclusiones y `FALLBACK`.
- Historial no utilizable por fallo HTTP, conexión, timeout o payload inválido: no invocar el batch; `historyAvailable: false`, sin exclusión de compras y `FALLBACK`. No afirmar que el historial está vacío ni que los candidatos no fueron comprados.
- Historial válido no vacío: consultar el batch. Categorías incompletas, payload inválido o fallo del batch producen `FALLBACK` con `historyAvailable: true`, excluyendo los IDs devueltos por Ventas. Distinguir errores `401`/`403` del batch de otros `4xx` y de `5xx` en logs y métricas, sin secretos.
- Personalizar solo si todos los IDs tienen categorías no vacías y existe al menos un candidato de puntaje `1` fuera del historial devuelto. Categorías repetidas cuentan una vez; el puntaje es binario, sin frecuencia ni recencia. No hay personalización parcial.

Una respuesta batch estructuralmente válida es incompleta si falta un ID solicitado o su categoría es nula o vacía. JSON o estructura incorrectos, colección ausente o inválida, elemento nulo, ID inválido, no solicitado o duplicado constituyen payload inválido. Ambos casos impiden personalización.

Según la SSOT y la spec, los candidatos deben ser eventos publicados y futuros. Se solicitan páginas positivas desde `page=1` hasta `totalPages`, conservando el orden propietario `startsAt ASC` durante el recorrido y deduplicando por `eventId`. Antes del scoring y del ranking, `ms-recomendaciones` descarta los candidatos con `startsAt <= now()`, usando el reloj al procesar la solicitud. Este filtro permite cumplir el requisito de candidatos futuros de la SSOT §5.2 y de `event-recommendations` en el momento de la comparación, sin cambiar el TTL de 2 minutos ni la paginación de Eventos; no garantiza que un evento siga siendo futuro al terminar la respuesta. No se modifica el orden del catálogo ni se exige snapshot si cambia durante el recorrido. Con `totalPages=0` se responde `200`, `FALLBACK` y lista vacía, con `historyAvailable` según Ventas.

Con historial válido se excluyen únicamente los IDs efectivamente devueltos, como máximo 20; no se garantiza excluir compras anteriores omitidas. Después de recolectar y deduplicar el conjunto completo, el orden final es `score DESC, startsAt ASC, eventId ASC` para personalizado y `startsAt ASC, eventId ASC` para fallback. Los candidatos de puntaje `0` solo completan el límite personalizado si existe al menos un `1`. Si hay menos resultados que `limit`, se devuelven todos; si todos los candidatos están en el historial devuelto, la lista es vacía.

La respuesta exitosa contiene `source`, `historyAvailable` y `recommendations`. Cada recomendación expone exactamente `eventId`, `name`, `description`, `type`, `participants`, `startsAt` y `location`; no expone categoría, puntaje ni URL. **Verificación pendiente:** contrastar mediante pruebas la exposición de `description` en el listado público con su contrato y la implementación existente antes de integrar; la SSOT ya documenta su mapeo.

La consulta pública del catálogo tiene prioridad sobre el fallback de Ventas o batch: timeout, conexión o HTTP `5xx` producen `503`; otros errores HTTP o payload inválido producen `502`. Solo un catálogo correcto permite devolver un resultado exitoso, incluido fallback.

### 6. Caché del catálogo en `ms-eventos`

**Aprobado por la SSOT y la spec:** PostgreSQL continúa siendo la fuente de verdad. Redis 7 es una optimización de lecturas públicas mediante Cache-Aside: un hit vigente se devuelve desde caché; ante miss se consulta PostgreSQL y se carga el resultado. No se cachean recomendaciones ni datos ajenos al catálogo público. La estrategia debe preservar los contratos existentes del detalle y el listado públicos, incluida su pertenencia al conjunto público y futuro, con la excepción temporal aceptada para listados descrita en la sección 7.

**Alcance actual — búsqueda pública diferida:** la caché cubre el listado público (`GET /api/v1/events`) y el detalle público (`GET /api/v1/events/{eventId}`). `ms-eventos` no expone una búsqueda pública: el listado solo admite `page` y `size`, con orden fijo `startsAt ASC`, y ningún consumidor del repositorio depende de una búsqueda. Cachear un contrato inexistente obligaría a definir primero su ruta, criterios y orden, así que la búsqueda se difiere a la tarea 2.6 de este cambio. Cuando se implemente, aplicará las reglas de esta sección y de la sección 7 previstas para búsquedas: TTL fijo de 2 minutos y claves por generación.

Los TTL son 15–60 minutos para detalles y 2–5 minutos para listados y búsquedas. Disponibilidad, cupos y precios, si se cachean, usan 10–30 segundos; también pueden mantenerse sin caché. **Aprobado por la SSOT y la spec:** el TTL concreto de listados y búsquedas es de 2 minutos. Para el MVP el detalle comienza con 15 minutos configurables dentro de su rango, y disponibilidad, cupos y precios permanecen sin caché, con lectura directa desde PostgreSQL. El TTL complementa la invalidación, no la reemplaza.

**Acuerdo del usuario para este diseño:** si Redis no está disponible, las consultas continúan directamente contra PostgreSQL; el fallo de Redis no se convierte en error funcional ni en `502`/`503` cuando PostgreSQL puede responder. No se usan datos obsoletos como fallback. Al recuperarse Redis, Cache-Aside reconstruye progresivamente la caché mediante consultas, sin precarga masiva. Los errores de Redis se registran sin información sensible. Esto no altera los contratos de fallos remotos ni la independencia del recomendador; la SSOT y la spec no detallan todavía esta política de disponibilidad.

### 7. Invalidación, Outbox y coordinación

**Aprobado por la SSOT y la spec — mutaciones explícitas:** las modificaciones confirmadas de atributos que afectan el catálogo, publicación, despublicación y cambios de estado o fecha que alteran la pertenencia al conjunto público y futuro generan invalidación de los detalles, listados y búsquedas afectados. La modificación y el registro de la notificación se confirman atómicamente en una misma transacción PostgreSQL mediante Transactional Outbox. Una transacción revertida no deja una notificación confirmada.

La propagación a Redis es eventual. Outbox registra la notificación transaccionalmente y, con el mecanismo de entrega y reintentos, permite su propagación eventual; por sí solo no resuelve la carrera con lecturas concurrentes. Las notificaciones confirmadas no deben perderse; se reintentan los fallos temporales y las reentregas se procesan de forma idempotente. Outbox conserva la invalidación y puede limpiar generaciones antiguas. Se preservan las responsabilidades y contratos existentes de RabbitMQ, publicación e inicialización de inventario. Los cambios necesarios para la invalidación se integran sin sustituir esos flujos.

**Acuerdo del usuario para este diseño — generación global:** `catalog_generation` se almacena en PostgreSQL como fuente de verdad. Cada mutación relevante incrementa la generación en la misma transacción que modifica el catálogo y registra la notificación Outbox, sin depender de su procesamiento posterior. Cada lectura del catálogo consulta la generación vigente en PostgreSQL antes de acceder a Redis, incluso ante un posible hit; las claves de detalles, listados y búsquedas incluyen esa generación.

Una lectura que obtuvo la generación anterior antes del commit puede devolver datos anteriores y cargarlos bajo esa generación. Las solicitudes que consulten la generación después del commit utilizarán las claves de la nueva generación, sin depender de la velocidad del consumidor Outbox. Redis no es la autoridad de la generación; su pérdida o recuperación y las notificaciones atrasadas no deben hacer retroceder la generación de PostgreSQL. Consultar PostgreSQL en cada petición agrega un roundtrip y reduce parcialmente la descarga de la base, costo aceptado para el MVP.

La generación define la coordinación, pero su cumplimiento no se considera implementado ni verificado: deben comprobarse las carreras entre lecturas y commits, la correspondencia entre generación y datos cargados, las reentregas y la recuperación de Redis. Outbox, TTL o versionado genérico por sí solos no prueban esa garantía.

**Aprobado por la SSOT y la spec — caducidad natural:** la llegada de `startsAt` no modifica datos ni genera una notificación Outbox. Sin TTL dinámico ni mecanismos adicionales de caducidad, se acepta que un evento que comienza mientras un listado o búsqueda está cacheado permanezca en ese resultado solo hasta el vencimiento natural de su entrada, cuyo TTL fijo es de 2 minutos, sin extender su vigencia ni sumar otros 2 minutos después de vencer. La generación por mutaciones tampoco detecta el mero paso del tiempo; no se garantiza la retirada inmediata ni la sincronización de páginas cacheadas en momentos diferentes.

El filtro de `ms-recomendaciones` descrito en la sección 5 descarta candidatos ya iniciados al procesar la solicitud, pero no modifica ni corrige el listado público de `ms-eventos`. La SSOT y `event-catalog-cache` aceptan formalmente la inclusión temporal acotada en listados y búsquedas; esta aceptación no depende del filtro del recomendador.

## Risks / Trade-offs

- **[Historial acotado]** → La exclusión cubre solo los IDs devueltos por Ventas; el fallback sin historial utilizable no excluye compras.
- **[Páginas cambiantes o fechas iguales]** → El recorrido del catálogo no ofrece snapshot y Ventas no define desempate secundario. Se debe probar la paginación y deduplicación respetando esas restricciones sin prometer una vista consistente no acordada.
- **[Redis y consistencia]** → Según el acuerdo del usuario, Redis caído no bloquea el catálogo si PostgreSQL responde. La generación global requiere una lectura de PostgreSQL por petición; la garantía contra recargas obsoletas permanece pendiente de implementación y verificación.
- **[Caducidad natural]** → La llegada de `startsAt` no genera Outbox. Un listado o búsqueda puede incluir eventos ya iniciados hasta el vencimiento natural de su entrada de 2 minutos, sin prórroga; la SSOT y la spec aceptan esta limitación y el filtro de Recomendaciones no modifica el endpoint público.
- **[Credenciales y exposición]** → Validar las rutas internas y la clave pública conforme a la sección 2; no registrar tokens ni material de clave.
- **[Dependencias remotas]** → Mantener separados los fallbacks de historial y batch de los errores prioritarios del catálogo.

## Migration Plan

1. Implementar y verificar los contratos internos de Ventas y Eventos sin alterar las rutas existentes; verificar el campo `description` del catálogo público.
2. Integrar la caché en Eventos, su configuración externa, la generación global y la invalidación transaccional, preservando los flujos existentes. Implementar y verificar la coordinación de lectura, escritura e invalidación antes de declarar cumplida la garantía de la spec. Aplicar el TTL fijo de 2 minutos al listado público y mantener visible la limitación aceptada del endpoint público. La búsqueda pública se incorpora después, en la tarea 2.6, con el mismo TTL fijo de 2 minutos.
3. Integrar Recomendaciones como proceso opcional con su configuración, credenciales y clientes HTTP; verificar el filtro temporal de candidatos y los escenarios de seguridad, paginación, fallback y fallos independientes.
4. Para volver atrás, deshabilitar el recomendador y la optimización de caché sin cambiar la fuente PostgreSQL ni interrumpir compras o publicación; cualquier operación concreta de reversión de mensajes o migraciones debe conservar los flujos existentes.

## Parámetros y dependencias de partida (MVP)

Estos valores son operativos de partida para el MVP; no modifican la SSOT ni los contratos. Las propiedades indicadas se ajustan mediante sus variables de entorno correspondientes, salvo el TTL fijo de listados y búsquedas y la dependencia de build.

- **Caché:** listados y búsquedas usan TTL fijo de 2 minutos. En `ms-eventos`, `catalog.cache.detail-ttl` (`CATALOG_CACHE_DETAIL_TTL`) comienza en `15m` y puede ajustarse dentro de 15–60 minutos. Disponibilidad, cupos y precios se leen directamente de PostgreSQL, sin caché.
- **Redis local:** Redis 7 se provee como contenedor independiente fuera del Compose raíz, inicialmente accesible en `127.0.0.1:6379`. En `ms-eventos`, `spring.data.redis.host` (`SPRING_DATA_REDIS_HOST`) comienza en `127.0.0.1` y `spring.data.redis.port` (`SPRING_DATA_REDIS_PORT`) en `6379`; ambos son ajustables por entorno. `spring.data.redis.connect-timeout` (`SPRING_DATA_REDIS_CONNECT_TIMEOUT`) y `spring.data.redis.timeout` (`SPRING_DATA_REDIS_TIMEOUT`, espera de respuesta) comienzan en `1s` cada uno y se configuran independientemente. Ante fallo o indisponibilidad de Redis se consulta PostgreSQL directamente, sin convertirlo en error funcional del catálogo cuando PostgreSQL responde.
- **Timeouts HTTP:** en `ms-recomendaciones`, `recommendations.http.sales.connect-timeout` (`RECOMMENDATIONS_HTTP_SALES_CONNECT_TIMEOUT`) y `recommendations.http.sales.read-timeout` (`RECOMMENDATIONS_HTTP_SALES_READ_TIMEOUT`) comienzan en `5s` cada uno. Para Eventos, `recommendations.http.events.connect-timeout` (`RECOMMENDATIONS_HTTP_EVENTS_CONNECT_TIMEOUT`) y `recommendations.http.events.read-timeout` (`RECOMMENDATIONS_HTTP_EVENTS_READ_TIMEOUT`) comienzan en `5s` cada uno, conforme a la SSOT. Son ajustables independientemente por integración y entorno.
- **Paginación e historial:** en `ms-ventas`, `sales.history.page-size` (`SALES_HISTORY_PAGE_SIZE`) comienza en `20` compras por página interna. En `ms-recomendaciones`, `recommendations.catalog.page-size` (`RECOMMENDATIONS_CATALOG_PAGE_SIZE`) comienza en `20` eventos por página solicitada y `recommendations.sales.max-events` (`RECOMMENDATIONS_SALES_MAX_EVENTS`) en `5` identificadores solicitados a Ventas. Son ajustables por entorno: los tamaños de página son positivos y `maxEvents` permanece en `1..20`. Estos valores no cambian la paginación ni los límites de los contratos HTTP.
- **JJWT:** el build de `ms-recomendaciones` usa inicialmente `0.12.6` mediante la propiedad Maven `jjwt.version`, compartida por sus módulos JJWT; puede ajustarse en el build, no en tiempo de ejecución.

## Verificaciones e integraciones a cubrir en tareas

- Implementar e integrar la validación de token en la cadena de seguridad de Ventas y verificarla sin ampliar el alcance del filtro JWT ni alterar las rutas existentes.
- Verificar mediante pruebas `description` en el listado público contra el contrato y la implementación existente antes de integrar Recomendaciones.
- **Bloqueo de cumplimiento:** implementar y verificar la coordinación mediante `catalog_generation`, incluidas carreras entre lecturas y commits, correspondencia entre generación y datos cargados, reentregas y recuperación de Redis, antes de declarar cumplida la garantía de `event-catalog-cache` contra recargas obsoletas.
