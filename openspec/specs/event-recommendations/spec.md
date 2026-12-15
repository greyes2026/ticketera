# event-recommendations Specification

## Purpose

Ofrece recomendaciones opcionales de eventos a clientes autenticados a partir de sus compras y del catálogo público, sin acoplar la navegación ni las compras a esta capacidad.

## Requirements

### Requirement: Acceso autenticado y contexto del cliente
La API `GET /api/v1/recommendations` SHALL operar en modo `STATELESS`, validar localmente JWT firmados con RS256 y exigir el rol `CLIENTE`. El cliente se identificará exclusivamente mediante el claim `sub`. La clave pública se carga al iniciar desde la propiedad `jwt.public-key`, alimentada por `JWT_PUBLIC_KEY`, y no se registra su material.

#### Scenario: Cliente autenticado consulta recomendaciones
- **WHEN** la petición incluye un JWT válido con los claims obligatorios `sub` no vacío, `exp` y `roles` como array no vacío de roles conocidos (`CLIENTE`, `EVENT_OWNER`, `ADMINISTRADOR`) y únicos, y contiene el rol `CLIENTE`
- **THEN** la API procesa la consulta para el cliente identificado por `sub`

#### Scenario: JWT ausente o inválido
- **WHEN** falta el JWT o no cumple la validación de firma RS256 y expiración sin tolerancia de reloj, presenta `sub` ausente o vacío, o carece del claim `exp`
- **THEN** la API responde `401 Unauthorized`

#### Scenario: Claim roles ausente o inválido
- **WHEN** el claim `roles` está ausente, no es un array no vacío, contiene un rol desconocido o tiene roles duplicados
- **THEN** la API responde `401 Unauthorized`

#### Scenario: JWT válido sin rol de cliente
- **WHEN** el JWT cumple todas las condiciones de validación, incluido un array `roles` válido con roles conocidos (`CLIENTE`, `EVENT_OWNER`, `ADMINISTRADOR`) y únicos, pero no incluye `CLIENTE`
- **THEN** la API responde `403 Forbidden`

#### Scenario: Clave de firma ausente o inválida
- **WHEN** el servicio inicia sin una clave pública RSA PEM X.509 / SubjectPublicKeyInfo válida de al menos 2048 bits
- **THEN** el servicio no inicia y no registra el material de la clave

#### Scenario: Sin autoridad de cliente proporcionada por el solicitante
- **WHEN** una petición intenta indicar un `clientId` distinto de la identidad autenticada
- **THEN** la API no utiliza ese valor para consultar el historial de otro cliente

### Requirement: Límite de recomendaciones
La API SHALL aceptar el parámetro opcional `limit` con valor predeterminado `5` y rango inclusivo de `1` a `20`.

#### Scenario: Límite predeterminado
- **WHEN** una petición autenticada no especifica `limit`
- **THEN** la API procesa la solicitud con límite `5`

#### Scenario: Límite fuera de rango
- **WHEN** `limit` es `0`, negativo o superior a `20`
- **THEN** la API responde `400 Bad Request` sin corregir ni limitar silenciosamente el valor

### Requirement: Fuentes y aislamiento del recomendador
El recomendador SHALL obtener el historial desde la API interna de Ventas, sus categorías desde la API interna de Eventos y los candidatos desde la API pública de Eventos. No SHALL consultar sus bases de datos o clases internas, ni utilizar preferencias declaradas.

#### Scenario: Consulta del historial del cliente
- **WHEN** el recomendador consulta `GET /api/v1/internal/clients/{clientId}/purchased-events`
- **THEN** utiliza el `clientId` autenticado, envía `X-Service-Token` y no reenvía el JWT del cliente

#### Scenario: Consulta del catálogo público
- **WHEN** el recomendador solicita candidatos a `GET /api/v1/events?page={page}&size={size}`
- **THEN** accede a la API pública mediante HTTP, sin enviar JWT de usuario ni reenviar el JWT del cliente

#### Scenario: Consulta de categorías del historial
- **WHEN** Ventas devuelve un historial válido con entre 1 y 20 identificadores
- **THEN** el recomendador consulta `POST /api/v1/internal/events/categories` mediante HTTP, con `Content-Type: application/json`, `X-Service-Token` y un cuerpo con los identificadores recibidos como entre 1 y 20 cadenas no nulas, no vacías y sin duplicados, por ejemplo `{"eventIds":["evt-1","evt-2"]}`
- **AND** la ruta se autoriza exclusivamente mediante `X-Service-Token`, que un JWT de usuario no sustituye; el token se compara en tiempo constante o equivalente y su valor no se registra en logs, sin modificar la seguridad de las rutas existentes de Eventos
- **AND** Eventos consulta los eventos solicitados, incluidos los históricos, sin filtros por publicación, estado ni fecha

#### Scenario: Servicio opcional no disponible
- **WHEN** `ms-recomendaciones` está caído o deshabilitado
- **THEN** la navegación normal del catálogo y el proceso de compra siguen disponibles sin depender de este servicio

### Requirement: Validación del historial de Ventas
El recomendador SHALL validar el payload de Ventas antes de consultar categorías: `eventIds` debe ser una lista de cero a 20 cadenas no nulas, no vacías y sin duplicados.

#### Scenario: Payload de historial inválido
- **WHEN** Ventas responde con éxito pero falta `eventIds`, es `null` o no es una lista, o contiene identificadores nulos, vacíos, duplicados, de tipo incorrecto o más de 20 elementos
- **THEN** el recomendador no invoca el batch, no corrige ni descarta identificadores, no trunca ni reintenta el lote y considera el historial no utilizable
- **AND** si el catálogo público responde correctamente, devuelve `200 OK`, `source: "FALLBACK"` y `historyAvailable: false`, sin aplicar exclusión de compras y con hasta `limit` candidatos ordenados por `startsAt ASC`, luego `eventId ASC`

### Requirement: Resolución completa de categorías
El recomendador SHALL validar la respuesta batch y aplicar puntuación personalizada únicamente si cada `eventId` solicitado tiene una categoría no vacía; no SHALL personalizar parcialmente.

#### Scenario: Categorías resueltas para todo el historial
- **WHEN** el batch responde `200 OK` con la estructura `{"categories":[{"eventId":"...","categoryId":"..."}]}` y una entrada válida con categoría no vacía para cada `eventId` solicitado
- **THEN** el recomendador puede aplicar la puntuación y selección personalizadas

#### Scenario: Resolución de categorías incompleta
- **WHEN** el payload batch es estructuralmente válido pero falta algún `eventId` solicitado o su `categoryId` es nulo o vacío
- **THEN** el recomendador considera incompleta la resolución y no aplica puntuación personalizada; el batch puede omitir eventos inexistentes o cuya categoría no pueda resolverse

#### Scenario: Payload batch inválido
- **WHEN** el JSON o la estructura son inválidos, falta `categories` o no es una colección, un elemento es nulo o tiene un `eventId` inválido, o aparece un ID no solicitado o duplicado
- **THEN** el recomendador considera inválido el payload y no aplica puntuación personalizada

### Requirement: Selección de candidatos públicos
La API SHALL recomendar únicamente eventos públicos, publicados y futuros obtenidos del catálogo de Eventos, y SHALL conservar la paginación y deduplicar candidatos por `eventId`. Un evento es futuro si y solo si `startsAt > now()`. En cada solicitud, el recomendador SHALL comprobar esta condición usando el reloj al procesarla y descartar los candidatos con `startsAt <= now()` antes del scoring y del ranking, tanto en el flujo personalizado como en el fallback.

#### Scenario: Recorrido de las páginas del catálogo
- **WHEN** el catálogo informa páginas disponibles
- **THEN** el recomendador solicita las páginas desde `page=1` hasta `totalPages`, con `page` y `size` positivos y numeración desde `1`, y elimina duplicados por `eventId` sin alterar el orden propietario `startsAt ASC` para recorrerlas

#### Scenario: Evento iniciado en una entrada cacheada vigente
- **WHEN** un evento incluido en un listado o búsqueda cacheado de `ms-eventos` alcanza su `startsAt` mientras la entrada está vigente
- **THEN** el catálogo puede entregarlo temporalmente hasta el vencimiento natural de esa entrada, cuyo TTL fijo es de 2 minutos, sin extenderlo ni sumar otros 2 minutos, conforme a la SSOT y a `event-catalog-cache`

#### Scenario: Candidato con inicio futuro
- **WHEN** un candidato público y publicado tiene `startsAt > now()` al comprobarlo durante el procesamiento de la solicitud
- **THEN** se considera futuro y puede participar en la selección según las demás reglas aplicables

#### Scenario: Candidato iniciado o en el instante de inicio
- **WHEN** un candidato del catálogo tiene `startsAt < now()` o `startsAt = now()` al comprobarlo durante el procesamiento de la solicitud, incluso si proviene de una entrada cacheada vigente
- **THEN** el recomendador lo descarta antes del scoring y del ranking, tanto en el flujo personalizado como en el fallback
- **AND** el conjunto de candidatos utilizado para construir recomendaciones contiene exclusivamente eventos futuros en el momento de la comparación
- **AND** esta validación no altera el catálogo, su paginación ni el TTL de 2 minutos de sus listados y búsquedas

#### Scenario: Todos los candidatos han iniciado
- **WHEN** el catálogo responde correctamente con candidatos pero todos tienen `startsAt <= now()` al comprobarlos durante el procesamiento de la solicitud
- **THEN** la API responde `200 OK` con `source: "FALLBACK"`, `recommendations: []` y `historyAvailable` según el resultado de la consulta de Ventas

#### Scenario: Catálogo sin candidatos
- **WHEN** Eventos responde correctamente con `totalPages = 0`
- **THEN** la API responde `200 OK` con `source: "FALLBACK"`, `recommendations: []` y `historyAvailable` según el resultado de la consulta de Ventas, sin convertir el catálogo vacío en un error ni inventar candidatos

#### Scenario: Datos de presentación de cada recomendación
- **WHEN** la API devuelve un evento recomendado
- **THEN** el elemento expone exactamente `eventId`, `name`, `description`, `type`, `participants`, `startsAt` y `location`, sin `categoryId`, puntaje ni URL de navegación

### Requirement: Puntuación y orden de resultados personalizados
La API SHALL asignar puntuación binaria por coincidencia de categoría, sin ponderar frecuencia ni recencia de compras, y SHALL producir resultados deterministas. El orden final SHALL aplicarse sobre el conjunto completo de candidatos recolectados y deduplicados antes de limitar los resultados: `startsAt ASC, eventId ASC` en fallback y `score DESC, startsAt ASC, eventId ASC` en personalizado.

#### Scenario: Coincidencia de categoría
- **WHEN** la categoría de un candidato coincide con una categoría presente en los eventos del historial devuelto por Ventas
- **THEN** el candidato recibe puntuación `1`, y cada categoría del historial cuenta una sola vez

#### Scenario: Sin coincidencia de categoría
- **WHEN** la categoría de un candidato no coincide con ninguna categoría de los eventos del historial devuelto por Ventas
- **THEN** el candidato recibe puntuación `0` y una categoría desconocida no interrumpe el cálculo ni el fallback

#### Scenario: Orden y exclusión de eventos del historial
- **WHEN** existe al menos un candidato cuyo `eventId` no está incluido en el historial devuelto por Ventas y tiene puntuación `1`
- **THEN** la API excluye los eventos cuyos `eventId` están en el historial devuelto por Ventas y ordena los candidatos por puntuación descendente, `startsAt ASC` y `eventId ASC`

#### Scenario: Completar el límite con candidatos sin coincidencia
- **WHEN** existe al menos un candidato cuyo `eventId` no está incluido en el historial devuelto por Ventas y tiene puntuación `1`, y los candidatos coincidentes no alcanzan `limit`
- **THEN** completa el resultado con candidatos de puntuación `0` cuyos `eventId` no están incluidos en el historial devuelto, siguiendo el mismo orden por `startsAt ASC` y `eventId ASC`

#### Scenario: Resultados inferiores al límite
- **WHEN** hay menos candidatos disponibles que el valor de `limit`, en modo fallback o personalizado
- **THEN** la API devuelve todos los candidatos disponibles sin inventar resultados y conserva el orden correspondiente: `startsAt ASC`, `eventId ASC` en fallback; `score DESC`, `startsAt ASC`, `eventId ASC` en personalizado, independientemente de la cantidad devuelta

### Requirement: Fallback ante historial vacío o no utilizable
La API SHALL devolver `source: "FALLBACK"` cuando el historial esté vacío o no sea utilizable, falle la resolución de categorías o no existan coincidencias con `eventId` fuera del historial devuelto.

#### Scenario: Historial vacío
- **WHEN** Ventas responde correctamente con `{"eventIds":[]}` y el catálogo público responde correctamente
- **THEN** la API no invoca el batch, no considera incompleta la resolución de categorías y no excluye identificadores
- **AND** responde `200 OK` con `source: "FALLBACK"` y `historyAvailable: true`, y devuelve hasta `limit` candidatos públicos y futuros en orden `startsAt ASC`, luego `eventId ASC`

#### Scenario: Sin coincidencias personalizadas
- **WHEN** Ventas devuelve un historial válido, las categorías se resuelven completamente, el catálogo público responde correctamente y no queda ningún candidato con puntuación `1` cuyo `eventId` no esté incluido en el historial devuelto
- **THEN** la API devuelve `source: "FALLBACK"` y `historyAvailable: true`, excluye todos los eventos cuyos `eventId` están en el historial devuelto y ordena los candidatos restantes por `startsAt ASC`, luego `eventId ASC`

#### Scenario: Todos los eventos disponibles están incluidos en el historial
- **WHEN** Ventas devuelve un historial válido, el catálogo público responde correctamente y los `eventId` de todos sus eventos disponibles están incluidos en el historial devuelto
- **THEN** la API responde `200 OK` con `source: "FALLBACK"`, `historyAvailable: true` y `recommendations: []`

#### Scenario: Falla la consulta del historial
- **WHEN** Ventas presenta timeout, error de conexión o respuesta HTTP de error y el catálogo público responde correctamente
- **THEN** la API responde `200 OK` con `source: "FALLBACK"` y `historyAvailable: false`, devuelve hasta `limit` candidatos del catálogo público y futuro en orden `startsAt ASC`, luego `eventId ASC`, sin aplicar exclusión de compras ni afirmar que el historial esté vacío o que los eventos devueltos no hayan sido comprados

#### Scenario: Categorías no disponibles o no resolubles
- **WHEN** Ventas devuelve un historial válido no vacío y el batch presenta resolución incompleta, payload inválido, timeout, error de conexión o respuesta HTTP de error, mientras el catálogo público responde correctamente
- **THEN** la API responde `200 OK` con `source: "FALLBACK"` y `historyAvailable: true`, excluye los `eventId` devueltos por Ventas y entrega hasta `limit` candidatos restantes en orden `startsAt ASC`, luego `eventId ASC`

#### Scenario: Error de autorización del batch
- **WHEN** la API batch responde `401` o `403` después de que Ventas devuelve un historial válido
- **THEN** el recomendador distingue ese fallo de otros errores `4xx` y de los `5xx` en logs y métricas, sin registrar secretos, y aplica el fallback correspondiente

#### Scenario: Valor de origen de la respuesta
- **WHEN** la API devuelve una respuesta satisfactoria
- **THEN** `source` y `historyAvailable` están presentes; `historyAvailable` vale `true` si Ventas respondió correctamente con un payload válido, incluso con historial vacío o fallo del batch, y `false` si falló la consulta o el payload de Ventas es inválido
- **AND** `source` vale `PERSONALIZED` solo si `historyAvailable` es `true`, las categorías se resolvieron completamente y existe al menos un candidato con puntuación `1` cuyo `eventId` no está incluido en el historial devuelto; en los demás casos vale `FALLBACK`
- **AND** la exclusión de compras queda limitada a los `eventId` devueltos en el historial de Ventas, hasta el máximo de `20`, sin garantizar la exclusión de compras anteriores no incluidas en esa respuesta

### Requirement: Fallos del catálogo visibles para el consumidor
La API SHALL distinguir los fallos de Eventos del fallback por historial y no SHALL presentar una caída del catálogo como una recomendación válida.

#### Scenario: Catálogo no disponible
- **WHEN** la API pública del catálogo presenta timeout, error de conexión o respuesta HTTP `5xx`, incluso si Ventas o el batch también fallan
- **THEN** la API responde `503 Service Unavailable` en lugar de devolver fallback

#### Scenario: Respuesta inesperada del catálogo
- **WHEN** la API pública del catálogo devuelve una respuesta HTTP de error distinta de `5xx` o un payload inválido o inesperado, incluso si Ventas o el batch también fallan
- **THEN** la API responde `502 Bad Gateway` en lugar de devolver fallback
