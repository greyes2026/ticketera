# Ticketera — Etapa II
## Fuente única de verdad (SSOT) para OpenSpec

**Fecha:** 13 de diciembre de 2026
**Rama:** `feature/etapa-ii-ticketera`
**Change OpenSpec:** `etapa-ii-ticketera` (con `proposal.md` y las specs `event-recommendations`, `sales-inventory` y `event-catalog-cache`; sin `design.md` ni `tasks.md`).

---

## 1. Propósito y autoridad

Este documento es la referencia autoritativa para elaborar y revisar `proposal`, `design`, `specs` y `tasks` de OpenSpec para Etapa II.

Cuando los resúmenes anteriores se contradigan con decisiones posteriores, prevalece lo establecido aquí. En particular:

- El recomendador será un **microservicio independiente `ms-recomendaciones`**. Queda descartada la alternativa anterior de alojarlo como módulo dentro de `ms-eventos`.
- La primera versión utilizará **historial de compras y catálogo de eventos**.
- No se incorporarán preferencias declaradas ni se modificará `ms-identidad` en esta entrega.
- La ausencia de preferencias se documentará como deuda técnica y cumplimiento parcial del requisito funcional.

## 2. Objetivo y alcance funcional

Implementar un sistema de recomendaciones de eventos para clientes autenticados, como capacidad independiente y opcional de la ticketera.

Implementar la estrategia de caché para el catálogo público de eventos conforme a los criterios definidos en este documento (qué cachear, ubicación, política de invalidación y TTL por tipo de dato).

### 2.1 Fuentes a utilizar

El sistema de recomendaciones utilizará unicamente:

1. Historial de compras, obtenido mediante API de `ms-ventas`.
2. Catálogo de eventos, obtenido mediante API de `ms-eventos`.

## 3. Arquitectura y responsabilidades

### 3.1 Alojamiento

`ms-recomendaciones` será un **quinto microservicio independiente**, con proyecto Spring Boot, API y configuración propios. En el entorno de prueba acordado, los microservicios se ejecutan como procesos Java locales mediante `scripts/servicios-docentes.sh`; el `docker-compose.yml` raíz se utiliza únicamente para PostgreSQL y RabbitMQ.

### 3.2 Responsabilidades

| Servicio | Responsabilidad |
|---|---|
| `ms-identidad` | Identidad, autenticación, usuarios y roles existentes. Sin cambios de preferencias en esta entrega. |
| `ms-eventos` | Propietario del catálogo y de la taxonomía. Expone candidatos públicos y categorías de eventos históricos mediante APIs. |
| `ms-ventas` | Propietario de compras e historial. Expone API interna acotada para consultar eventos adquiridos por un cliente. |
| `ms-recomendaciones` | Orquesta la lectura de fuentes, aplica la estrategia y expone la API de recomendaciones. No es propietario de los datos de los otros servicios. |
| `ms-bitacora` | Auditoría/trazabilidad existente. No se prevén cambios salvo necesidad concreta verificada. |


### 3.3 Flujo lógico

1. El cliente autenticado invoca `ms-recomendaciones`.
2. Recomendaciones valida el JWT y obtiene el cliente desde `sub`.
3. Consulta el historial de `ms-ventas` mediante API interna y `X-Service-Token`.
4. Si el historial es válido y no vacío, consulta las categorías mediante la API interna de `ms-eventos`.
5. Obtiene candidatos del catálogo público de `ms-eventos` y aplica puntuación y selección.
6. Si no puede personalizar o no hay coincidencias, aplica fallback.
7. Devuelve el resultado con `source` (`PERSONALIZED` o `FALLBACK`) y la disponibilidad del historial en `historyAvailable`.

El recomendador no debe ser invocado obligatoriamente por la navegación del catálogo ni por el proceso de compra. Si está caído o deshabilitado, la ticketera debe seguir permitiendo consultar eventos y comprar.

## 4. Contratos HTTP acordados

Los contratos siguientes son la base acordada. OpenSpec debe contrastarlos con contratos existentes y código, y documentar cualquier ajuste compatible necesario.

### 4.1 `ms-ventas`: historial de eventos adquiridos

`GET /api/v1/internal/clients/{clientId}/purchased-events`

Parámetro opcional `maxEvents`:
- Predeterminado: `5`.
- Rango: `1..20`.
- `0`, negativos o superiores a `20`: `400 Bad Request`.
- No corregir ni limitar silenciosamente valores inválidos.

Respuesta:

```json
{
  "eventIds": ["evt-123", "evt-456"]
}
```

Comportamiento:
- Devuelve identificadores de eventos comprados, no compras completas, importes, tickets, asientos ni zonas.
- Ordena las compras por `purchasedAt DESC`.
- Devuelve IDs únicos, conservando la aparición más reciente.
- Sin compras: `200 OK` con `{"eventIds":[]}`.
- Debe paginar/deduplicar correctamente; una página de compras no necesariamente equivale a `maxEvents` IDs distintos.

Seguridad:
- Ruta interna excluida del filtro JWT de usuario y autorizada exclusivamente por `X-Service-Token`.
- Token de servicio ausente o inválido: `401 Unauthorized`, incluso si se presenta un JWT de usuario válido; el JWT no sustituye al token de servicio.
- Incorporar validación específica para esta ruta sin alterar el alcance de `JwtAuthenticationFilter`, la seguridad de las demás rutas, el endpoint de compras, el cierre de ventas ni la denegación por defecto.
- Error interno inesperado: `500 Internal Server Error`.

### 4.2 `ms-recomendaciones`: API

Endpoint propuesto:

`GET /api/v1/recommendations`

Parámetro `limit`:
- Predeterminado: `5`.
- Mínimo: `1`; máximo: `20`.
- `0`, negativos o superiores a `20`: `400 Bad Request`.
- No ajustar automáticamente valores inválidos.

Autenticación y autorización:
- JWT válido obligatorio, validado localmente por `ms-recomendaciones` con implementación propia; no consultar a `ms-identidad` en cada petición ni compartir clases Java entre servicios.
- Algoritmo admitido: `RS256`; verificar firma con clave pública RSA.
- La clave pública se carga al iniciar desde la propiedad `jwt.public-key`, alimentada por la variable `JWT_PUBLIC_KEY`, en PEM X.509 / SubjectPublicKeyInfo. Exigir RSA de al menos 2048 bits; si falta o es inválida, el servicio no debe iniciar. No registrar el material de la clave.
- Claims obligatorios: `sub` no vacío, `exp` y `roles` como array no vacío de roles conocidos y únicos. Roles conocidos del sistema: `CLIENTE`, `EVENT_OWNER`, `ADMINISTRADOR`. Validar expiración sin tolerancia de reloj, conforme al contrato observado en Identidad.
- Además de JWT válido, exigir el rol `CLIENTE`.
- JWT ausente o inválido: `401 Unauthorized`.
- JWT válido sin rol `CLIENTE`: `403 Forbidden`.
- El `clientId` se obtiene exclusivamente de `sub`. No aceptar un `clientId` libre como autoridad para consultar recomendaciones de otro usuario.
- Servicio sin sesión HTTP (`STATELESS`).

Respuesta exitosa, con catálogo vacío e historial consultado correctamente:

```json
{
  "source": "FALLBACK",
  "historyAvailable": true,
  "recommendations": []
}
```

`source` es obligatorio y solo admite:
- `PERSONALIZED`: se aplicó la estrategia personalizada y se encontraron candidatos coincidentes.
- `FALLBACK`: se devolvió el resultado alternativo.

`historyAvailable` es obligatorio en las respuestas exitosas: vale `true` si Ventas respondió correctamente con un historial válido, incluso vacío, y `false` si falló la consulta o su payload es inválido. Un fallo de resolución de categorías no cambia el valor `true` de un historial válido. `PERSONALIZED` requiere `historyAvailable: true` y resolución completa de categorías; con `historyAvailable: false` el resultado es `FALLBACK`, conforme a la sección 5.3. Si el catálogo está vacío, `recommendations` es `[]`, con `FALLBACK` y el valor de `historyAvailable` correspondiente a la consulta de Ventas. Los errores de catálogo conservan los estados HTTP definidos y no se presentan como respuestas exitosas.

El DTO público de cada recomendación queda definido en la sección 8.8. La integración con Eventos debe mapear los campos necesarios desde su contrato HTTP, sin compartir clases Java entre microservicios.

**Consulta interna de categorías de Eventos**

`POST /api/v1/internal/events/categories`

Solicitud con `Content-Type: application/json` y `X-Service-Token`:

```json
{
  "eventIds": ["evt-1", "evt-2"]
}
```

La lista contiene entre 1 y 20 cadenas no nulas, no vacías y sin duplicados. Se consultan los eventos solicitados sin filtros por publicación, estado ni fecha, incluidos eventos históricos.

Respuesta exitosa `200 OK`:

```json
{
  "categories": [
    {"eventId": "evt-1", "categoryId": "MUSICA"}
  ]
}
```

La respuesta contiene los eventos cuya categoría pudo resolverse; puede omitir eventos inexistentes o no resolubles. Los identificadores y categorías son cadenas no vacías; las categorías nulas o vacías en elementos estructuralmente válidos indican resolución incompleta.

La ruta se autoriza exclusivamente mediante `X-Service-Token`: un JWT de usuario no lo sustituye. La comparación del token es en tiempo constante o equivalente, su valor no se registra en logs y la autorización no modifica la seguridad de las rutas existentes de `ms-eventos`. Los códigos HTTP y formatos de error específicos para solicitudes inválidas quedan pendientes de diseño.

## 5. Estrategia de recomendación

### 5.1 Puntuación

- Puntuación binaria: `1` si la categoría del candidato coincide con alguna categoría presente en los eventos del historial; `0` si no coincide.
- Cada categoría cuenta una sola vez.
- Sin ponderación por frecuencia ni recencia.
- La fecha de compra no modifica la puntuación.
- La estrategia debe ser determinista y estar cubierta por pruebas.
- Solo se personaliza si el historial válido no está vacío y la consulta batch resuelve una categoría no vacía para cada `eventId` recibido; no se permite personalización parcial.

### 5.2 Candidatos

Los candidatos provienen exclusivamente del catálogo público de eventos publicados y futuros. No exponer borradores, eventos privados ni eventos propios no públicos de un organizador.

En los listados y búsquedas cacheados del catálogo público de `ms-eventos` se acepta que un evento cuyo `startsAt` llega durante la vigencia de una entrada permanezca visible solo hasta el vencimiento natural de esa entrada, con TTL fijo de 2 minutos; no se extiende su vigencia ni se suman otros 2 minutos después de vencer. No se incorporan mecanismos adicionales de caducidad temporal en Eventos. Antes del scoring y del ranking, `ms-recomendaciones` descarta los candidatos con `startsAt <= now()` usando el reloj al procesar la solicitud, para mantener el requisito estricto de candidatos futuros en ese momento; este filtro no modifica el catálogo público.

`ms-recomendaciones` consume la API de `ms-eventos`. No puede reutilizar directamente `EventRepository`, `EventService` ni su BD por estar en otro proceso. Inspeccionar si el endpoint público existente entrega todos los campos necesarios y cómo recorrer la paginación.

### 5.3 Fallback

Aplicar `source: "FALLBACK"` cuando:
1. Ventas responde correctamente con `{"eventIds":[]}`: no se invoca el batch, no hay resolución incompleta ni identificadores que excluir y `historyAvailable` es `true`.
2. No queda ningún candidato con puntuación `1` cuyo `eventId` esté fuera del historial devuelto.
3. La consulta de Ventas falla por timeout, conexión o respuesta HTTP de error, o devuelve un payload inválido: no se invoca el batch ni se excluyen compras y `historyAvailable` es `false`.
4. El historial es válido y no vacío, pero el batch falla por timeout, conexión o respuesta HTTP de error, devuelve un payload inválido o no resuelve todas las categorías: `historyAvailable` es `true` y se excluyen los identificadores devueltos por Ventas.

Si el catálogo público responde correctamente, devolver `200 OK` con `source: "FALLBACK"` y hasta `limit` candidatos públicos, publicados y futuros, ordenados por `startsAt ASC` y luego `eventId ASC`; si hay menos, devolver todos los disponibles. La exclusión en todos los casos con historial válido, incluido el fallback por categorías, se limita a los `eventId` efectivamente devueltos por Ventas, hasta 20; no se garantiza excluir compras anteriores no incluidas en esa respuesta. Si no hay historial utilizable, no se afirma que esté vacío ni que los eventos devueltos no hayan sido comprados.

Antes de invocar el batch, Recomendaciones valida que `eventIds` exista y sea una lista de cero a 20 cadenas no nulas, no vacías y sin duplicados. Una propiedad ausente, nula o de otro tipo, o una lista que incumpla estos invariantes, es inválida: no se corrigen ni descartan valores, no se trunca ni se reintenta el lote.

La respuesta batch es estructuralmente válida pero incompleta si falta algún `eventId` solicitado o su `categoryId` es nulo o vacío. Es inválida si el JSON o la estructura no son los esperados, falta `categories` o no es una colección, un elemento es nulo o carece de `eventId` válido, contiene un ID no solicitado o repite un ID. Ninguno de estos casos habilita puntuación personalizada.

Las reglas funcionales de orden, exclusión de eventos comprados, uso de candidatos con puntuación `0`, valor de `source`, catálogo vacío y resultados inferiores a `limit` ya están cerradas en la sección 8.7. No deben volver a tratarse como pendientes ni proponerse nuevamente para validación.

## 6. Resiliencia y aislamiento del core

`ms-recomendaciones` es opcional. Su indisponibilidad no debe bloquear ni degradar la navegación normal del catálogo ni las compras.

Para consultar el historial:
- Usar `X-Service-Token`; no reenviar el JWT del cliente a Ventas.
- Configurar timeout específico.
- Manejar timeout, conexión fallida y respuestas HTTP de error.
- Ante fallo de Ventas, continuar con el fallback y la indicación de disponibilidad del historial definidos en la sección 5.3.
- No alterar el cierre de ventas ni sus clientes HTTP existentes.

El catálogo público debe responder correctamente para devolver recomendaciones: su fallo prevalece sobre cualquier fallback de Ventas o del batch. Timeout, conexión o HTTP `5xx` del catálogo producen `503`; otros errores HTTP o payload inválido producen `502`. Los errores `401` o `403` del batch producen fallback con historial válido y se distinguen de otros `4xx` y de `5xx` en logs y métricas, sin registrar secretos.

## 7. Inventario técnico relevado y directivas

### 7.1 `ms-ventas`

Reutilizar:
- Entidad `Purchase`.
- Campo `Purchase.eventId`.
- `PurchaseRepository.findByClientIdOrderByPurchasedAtDesc(...)`.

No cargar ni recorrer `Ticket` si `Purchase.eventId` proporciona la señal necesaria.

Incorporar:
- Controlador y servicio del endpoint interno de historial.
- Validación de `maxEvents`.
- Paginación y deduplicación por `eventId`, conservando la compra más reciente.
- Componente específico para validar `X-Service-Token`.
- Pruebas de autorización, parámetros, orden, deduplicación y ausencia de compras.

Preservar:
- `POST /api/v1/purchases`.
- Alcance actual de `JwtAuthenticationFilter`.
- `/api/v1/internal/events/*/sales-close`.
- Comportamiento de compra y cierre de ventas.
- Rechazo de rutas no autorizadas, salvo ampliación explícita de la nueva ruta.

### 7.2 `ms-eventos`

Evaluar/reutilizar mediante API:
- Endpoint público de consulta de eventos.
- API interna batch de categorías para eventos históricos, según la sección 4.2.
- `EventRepository.findPublicPublishedEvents(...)` como implementación interna existente, no como dependencia directa de Recomendaciones.
- `EventResponse` como referencia del modelo expuesto, sujeto al contrato HTTP real.

No acoplar `ms-recomendaciones` a clases internas de `ms-eventos`.

Preservar:
- `EventController` y `EventService` (sin romper contratos existentes).
- `SalesCloseClient` y su comportamiento.
- Flujos actuales de publicación e inicialización de inventario basados en RabbitMQ y Outbox; la estrategia de caché de la sección 10 puede incorporar los mecanismos de invalidación necesarios en `ms-eventos` sin alterar esos flujos existentes.

### 7.3 `ms-identidad`

No modificarlo para incorporar preferencias. La autenticación/JWT existente puede servir como referencia contractual, pero `ms-recomendaciones` debe configurar y probar su propia validación JWT. No asumir que filtros o clases Java se comparten entre proyectos.

### 7.4 Nuevo `ms-recomendaciones`

Incorporar:
- Proyecto Spring Boot y configuración propia.
- API de recomendaciones.
- Validación JWT y extracción segura de `sub`.
- Cliente HTTP para historial de Ventas con `X-Service-Token`.
- Cliente HTTP para catálogo público de Eventos.
- Cliente HTTP para el batch interno de categorías de Eventos, con `X-Service-Token`.
- Servicio/motor con puntuación, ordenamiento, fallback y `source`.
- Manejo de timeouts y errores de dependencias.
- Incorporación al mecanismo de ejecución local mediante `scripts/servicios-docentes.sh` y documentación de ejecución.
- Pruebas unitarias y de integración proporcionales al alcance.

No crear BD propia, copia persistente del catálogo, réplica del historial ni mecanismos de mensajería, Outbox o precálculo para el funcionamiento del recomendador.

## 8. Relevamiento técnico realizado en la rama `feature/etapa-ii-ticketera`

### 8.1 Seguridad JWT de `ms-identidad` como contrato de referencia

Archivos inspeccionados:
- `ms-identidad/src/main/java/com/ticketera/identidad/config/SecurityConfig.java`
- `ms-identidad/src/main/java/com/ticketera/identidad/security/JwtAuthenticationFilter.java`
- `ms-identidad/src/main/java/com/ticketera/identidad/security/JwtPublicKeyConfig.java`

Hallazgos:
- Sesiones `STATELESS`; contexto de seguridad asociado a la petición, sin sesión HTTP.
- El filtro JWT se aplica en Identidad solamente a `/api/v1/users/**`; no asumir que su alcance es global.
- El filtro valida JWT firmado RS256, firma con clave pública, `sub` no nulo/no vacío, `exp` obligatorio y `roles` como array no vacío de roles conocidos y únicos.
- Roles conocidos: `CLIENTE`, `EVENT_OWNER`, `ADMINISTRADOR`. Los roles se convierten a authorities `ROLE_<rol>`.
- Token ausente o inválido deja la petición sin autenticar; las rutas protegidas responden 401.
- `JwtPublicKeyConfig` carga una clave RSA PEM X.509 / SubjectPublicKeyInfo desde `jwt.public-key`, configurada mediante `JWT_PUBLIC_KEY`; exige al menos 2048 bits y falla durante el arranque si falta o no es válida. El valor nunca se registra.
- El filtro documenta validación de expiración sin tolerancia de reloj.

Decisión cerrada para `ms-recomendaciones`:
- Implementar validación JWT propia, independiente y local, siguiendo ese contrato; no compartir filtros ni clases Java de Identidad.
- Exigir rol `CLIENTE` además del JWT válido.
- Responder 401 ante token ausente/inválido y 403 ante token válido sin `CLIENTE`.
- Tomar `clientId` exclusivamente de `sub`; no aceptar un identificador arbitrario del cliente en la API.
- Mantener el servicio `STATELESS`.

### 8.2 Seguridad actual de `ms-ventas` y token interno

Archivos inspeccionados:
- `ms-ventas/src/main/java/com/ticketera/ventas/config/SecurityConfig.java`
- `ms-ventas/src/main/java/com/ticketera/ventas/security/JwtAuthenticationFilter.java`
- `ms-ventas/src/main/java/com/ticketera/ventas/security/JwtPublicKeyConfig.java`
- `ms-ventas/src/main/java/com/ticketera/ventas/controller/PurchasesController.java`
- `ms-ventas/src/main/resources/application.yml`
- `ms-ventas/src/main/resources/application-local.yml`

Configuración actual de Spring Security:
- `STATELESS`; CSRF deshabilitado; HTTP Basic y form login deshabilitados.
- JWT scope actual limitado a `POST /api/v1/purchases` y `POST /api/v1/internal/events/*/sales-close`.
- `POST /api/v1/purchases` requiere `CLIENTE`.
- `POST /api/v1/internal/events/*/sales-close` requiere `EVENT_OWNER` o `ADMINISTRADOR`.
- `GET /actuator/health` y `GET /api/v1/events/*/availability` son públicos.
- Las demás rutas se deniegan (`anyRequest().denyAll()`).
- El cierre de ventas ya valida también `X-Service-Token` en el controlador. La comparación usa `MessageDigest.isEqual`; el token configurado vacío o el token recibido ausente/vacío se rechazan.
- La propiedad es `service.token`, alimentada por `SERVICE_TOKEN`. `application-local.yml` contiene un valor de prueba local; no usarlo como secreto de producción.
- `JwtPublicKeyConfig` usa el mismo esquema RSA PEM, mínimo 2048 bits y variable `JWT_PUBLIC_KEY` que Identidad.

Implicaciones para el nuevo endpoint de historial:
- `GET /api/v1/internal/clients/{clientId}/purchased-events` está excluido del filtro JWT de usuario y debe autorizarse exclusivamente mediante `X-Service-Token`; si el token falta o es inválido responde `401 Unauthorized`, incluso con un JWT de usuario válido, que no lo sustituye.
- Incorporar una regla explícita para esa ruta sin ampliar el `jwtScope` actual ni alterar compras, cierre de ventas o la denegación por defecto de las demás rutas.
- La solución concreta (filtro, matcher u otro mecanismo local) debe definirse inspeccionando y probando la cadena de filtros; no asumir que basta con validar el header en el controlador si Spring Security deniega antes la petición.
- Mantener la validación del token constante en tiempo con `MessageDigest.isEqual` o mecanismo equivalente y no registrar secretos.

### 8.3 Modelo y repositorio de compras de `ms-ventas`

Archivos inspeccionados:
- `ms-ventas/src/main/java/com/ticketera/ventas/domain/Purchase.java`
- `ms-ventas/src/main/java/com/ticketera/ventas/persistence/PurchaseRepository.java`

Hallazgos comprobados:
- `Purchase.clientId` y `Purchase.eventId` son `String`; `purchasedAt` es `OffsetDateTime`.
- `Purchase` mantiene relación `@OneToMany` con `Ticket` configurada `FetchType.EAGER`.
- La entidad tiene índices sobre `client_id`, `event_id` y `purchased_at DESC`.
- El repositorio declara `Page<Purchase> findByClientIdOrderByPurchasedAtDesc(String clientId, Pageable pageable)`.
- La búsqueda de código no encontró consumidores actuales de ese método fuera de su declaración.
- No se encontró lógica de recorrido de páginas/deduplicación en los servicios Java de Ventas.

Directiva de diseño:

- Implementar una consulta/proyección paginada que obtenga `eventId` y `purchasedAt`, evitando cargar la entidad `Purchase` completa y su colección EAGER de `Ticket`.
- Recorrer las páginas hasta reunir `maxEvents` identificadores distintos o agotar las compras. Deduplicar por `eventId`, conservando la compra más reciente.
- No incorporar un criterio secundario de desempate para compras con igual `purchasedAt`. No introducir un desempate por `id` ni establecer un orden contractual entre compras con la misma fecha.

### 8.4 API pública de catálogo en `ms-eventos`

Archivos inspeccionados:
- `ms-eventos/src/main/java/com/ticketera/eventos/web/EventController.java`
- `ms-eventos/src/main/java/com/ticketera/eventos/service/EventService.java`
- `ms-eventos/src/main/java/com/ticketera/eventos/persistence/EventRepository.java`
- `ms-eventos/src/main/java/com/ticketera/eventos/dto/PaginatedResponse.java`
- `ms-eventos/src/main/java/com/ticketera/eventos/dto/EventResponse.java`

Contrato real observado:
- `GET /api/v1/events?page=...&size=...` admite consulta anónima.
- Aunque `page` y `size` se declaran opcionales en el controlador, el servicio rechaza `null` y valores menores a 1; en la práctica ambos son obligatorios y positivos.
- La paginación es base 1. La respuesta contiene `content`, `page`, `size`, `totalElements` y `totalPages`.
- En la rama anónima, el servicio devuelve solamente eventos públicos futuros; el repositorio filtra `status = 'PUBLICADO'` y `startsAt > now`.
- Este comportamiento fue relevado sin considerar la caché de Etapa II; para listados y búsquedas cacheados se aplica la excepción acotada de la sección 5.2.
- La consulta actual ordena por `startsAt ASC`, sin criterio secundario `eventId`.
- El `EventResponse` declara `eventId`, `name`, `description`, `type`, `categoryId`, `participants`, `startsAt`, `location`, `status`, `configurationVersion` y `zones`.
- En `listEvents()` se mapean `eventId`, `name`, `description`, `type`, `categoryId`, `status`, `startsAt`, `location` y `participants`. El commit `6cc63aa` (`fix(eventos): include description in event listings`) agregó `resp.setDescription(event.getDescription())` al mapeo de cada `EventResponse`; la entidad `Event` ya dispone de ese atributo y sus accesores.
- Este comportamiento implementado debe verificarse con cobertura de prueba antes de integrar Recomendaciones.

Implicaciones:

- `ms-recomendaciones` consumirá el catálogo mediante el endpoint HTTP público de Eventos, sin enviar el JWT del usuario.
- Campos necesarios: `eventId`, `categoryId` y `startsAt` para el algoritmo; `name`, `type` y `location` para presentar las recomendaciones.
- Respetar la paginación del endpoint público: parámetros `page` y `size` positivos, con numeración desde 1.
- El orden del catálogo es `startsAt ASC`, sin criterio secundario `eventId`. No se modificará el orden del servicio propietario.

Recorrido del catálogo desde `ms-recomendaciones`:

- Solicitar las páginas desde `page=1` hasta alcanzar `totalPages`, utilizando los parámetros de paginación del endpoint público.
- Deduplicar los eventos recibidos por `eventId` durante el recorrido.
- No modificar el orden establecido por `ms-eventos` (`startsAt ASC`) para resolver la paginación.
- El recorrido no garantiza una vista consistente del catálogo si este cambia mientras se consultan sus páginas. No se requiere implementar un mecanismo de snapshot.

### 8.5 Configuración, puertos y despliegue relevados

Puertos declarados en `application.yml`:
- `ms-identidad`: 8081.
- `ms-eventos`: 8082.
- `ms-ventas`: 8083.
- `ms-bitacora`: 8084.
- Puerto de `ms-recomendaciones`: 8085.

Propiedades HTTP existentes:
- Ventas consume Eventos mediante `ms.eventos.url`, variable `MS_EVENTOS_URL`, valor local predeterminado `http://localhost:8082`.
- Eventos consume Ventas mediante `sales.base-url`, variable `SALES_BASE_URL`, valor local predeterminado `http://localhost:8083`.
- Ambos servicios usan `JWT_PUBLIC_KEY` y `SERVICE_TOKEN` en su configuración.
- El script `scripts/servicios-docentes.sh` no exporta actualmente `SALES_BASE_URL` ni `MS_EVENTOS_URL`; las variables nuevas que requiera Recomendaciones y las URLs necesarias deberán incorporarse al `.env` y al script al integrar el quinto servicio.

Clientes HTTP observados:
- Ventas usa `RestTemplate` en `EventExistenceVerificationService`.
- Eventos usa `RestClient` en `SalesCloseClient` y `RestClientConfiguration`.
- La configuración existente de `RestClient` usa `SimpleClientHttpRequestFactory` y establece timeout de conexión y lectura mediante `Duration`; el valor configurado para cierre de ventas es 5 segundos.
- `ms-recomendaciones` utilizará `RestClient` con `SimpleClientHttpRequestFactory` para consultar Eventos y Ventas. Los timeouts de conexión y lectura serán configurables de forma independiente para cada integración.
- Para la consulta de Eventos, ambos timeouts tendrán un valor predeterminado de 5 segundos y se configurarán mediante variables de entorno propias de `ms-recomendaciones`; no se reutilizará `EVENTS_SALES_CLOSE_TIMEOUT` ni otra variable de `ms-eventos`.

### 8.6 Stack Maven observado

- Los proyectos inspeccionados usan Java 21 y Spring Boot 3.5.7.
- `ms-eventos` declara JJWT 0.12.6 (`jjwt-api`, `jjwt-impl`, `jjwt-jackson`).
- `ms-identidad` declara JJWT 0.12.3 en los tres módulos.
- Para el nuevo servicio se propone mantener una sola versión de JJWT en sus tres módulos; 0.12.6 es una opción coherente con Eventos, a confirmar al crear el proyecto.
- `RestClient` está disponible mediante Spring Web; no se identificó necesidad de WebFlux para este flujo.

### 8.7 Decisiones de orden, exclusión y resultados insuficientes

Quedan cerradas las siguientes reglas funcionales:
- Fallback: `startsAt ASC`, luego `eventId ASC`.
- Personalizadas: puntaje DESC (1 antes que 0), luego `startsAt ASC`, luego `eventId ASC`.
- Cuando el historial es válido, excluir solo los `eventId` devueltos por Ventas, hasta 20, incluso en fallback por categorías incompletas o no resolubles; no se garantiza excluir compras anteriores omitidas. Sin historial utilizable no se aplica exclusión.
- En el resultado personalizado, los candidatos con puntaje 0 solo completan el `limit` si existe al menos un candidato con puntaje 1 cuyo `eventId` no está en el historial devuelto.
- `source = PERSONALIZED` únicamente con categorías completamente resueltas y al menos un candidato con puntaje 1 cuyo `eventId` no está en el historial devuelto; de lo contrario `FALLBACK`.
- Si Eventos responde correctamente con catálogo vacío, devolver `200 OK`, `source: "FALLBACK"` y lista vacía, con `historyAvailable` según el resultado de la consulta de Ventas.
- Si hay menos candidatos disponibles que `limit`, devolver todos los disponibles; no inventar resultados.
- Si los IDs de todos los eventos disponibles figuran en el historial devuelto, devolver `FALLBACK` con lista vacía.

### 8.8 Composición acordada del DTO público de recomendaciones

Cada elemento de `recommendations` expondrá exactamente estos campos:

- `eventId`
- `name`
- `description`
- `type`
- `participants`
- `startsAt`
- `location`

`categoryId` se utiliza internamente para calcular la coincidencia de categorías y no se expone. Tampoco se expone el puntaje. El frontend utilizará `eventId` para navegar a la ruta de detalle de Eventos; `ms-recomendaciones` no construye ni devuelve una URL de navegación.

### 8.9 Contrato interno de historial de Ventas: precisión de implementación

El endpoint `GET /api/v1/internal/clients/{clientId}/purchased-events` no existe todavía en el código inspeccionado. Tampoco se encontraron referencias actuales a `purchased-events`, `maxEvents` o `eventIds`.

La entidad `Purchase` contiene `clientId` y `eventId` como `String`, `purchasedAt` como `OffsetDateTime` y una relación `OneToMany` con `Ticket` configurada `FetchType.EAGER`. El repositorio existente declara `findByClientIdOrderByPurchasedAtDesc(String clientId, Pageable pageable)`.

Para el nuevo endpoint se deberá:
- Implementar una consulta paginada proyectada que evite cargar `Purchase` y la colección EAGER de `Ticket`, obteniendo los datos necesarios para ordenar y devolver `eventId`.
- Recorrer las páginas y deduplicar `eventId`, conservando la compra más reciente, hasta reunir `maxEvents` identificadores distintos o agotar las compras.
- Responder con `{"eventIds":[...]}`; sin compras, `200 OK` con `{"eventIds":[]}`.
- Validar `maxEvents` con default 5 y rango 1..20; valores inválidos producen `400`.

La seguridad de la ruta nueva deberá excluirla del filtro JWT de usuario y autorizar exclusivamente `X-Service-Token`, conforme a las secciones 4.1 y 8.2. `PurchasesController` ya contiene validación del token mediante `service.token` (`SERVICE_TOKEN`), rechazo de valores ausentes/vacíos y comparación constante en tiempo mediante `MessageDigest.isEqual`. La nueva regla de Spring Security debe permitir la ruta interna sin ampliar el alcance del filtro JWT ni modificar el comportamiento de compras y cierre de ventas. El endpoint actual de cierre de ventas requiere actualmente JWT/rol y además valida `X-Service-Token`; esa conducta debe preservarse.

Tratamiento de errores de Eventos acordado como comportamiento para registrar en design/spec:
- Indisponibilidad de `ms-eventos` (timeout o error de conexión): `503 Service Unavailable`.
- Respuesta HTTP de error o respuesta inválida/inesperada del catálogo: mapear según el contrato de integración; la propuesta acordada es `502 Bad Gateway` para respuesta remota inválida/inesperada y `503` para indisponibilidad.
- No ocultar la caída de Eventos como `FALLBACK` ni responder `204`.

---

## 9. Taxonomía de categorías

Estado relevado:
- `Event.categoryId` es `String`.
- `EventService.validateCreateEventRequest()` valida categorías fijas.
- La migración V2 contiene un `CHECK` con `MUSICA`, `DEPORTES`, `TEATRO`, `CONFERENCIAS` y `OTROS`.
- No existe entidad ni tabla catálogo de categorías.
- La validación actual distingue mayúsculas y minúsculas.

Decisiones:
- No reestructurar el modelo de categorías de Etapa I.
- No incorporar catálogo dinámico ni administración de categorías.
- El recomendador debe tolerar categorías desconocidas sin interrumpir el cálculo ni impedir el fallback.
- Registrar como deuda técnica la duplicación de taxonomía entre Java y PostgreSQL.

## 10. Estrategias de caché

### 10.1 Objetivo y alcance

Incorporar e implementar en Etapa II una estrategia de caché para optimizar las consultas al catálogo público de eventos.

### 10.2 Definición arquitectónica

La estrategia de caché parte de las siguientes definiciones:

- **Información a cachear:** catálogo público de eventos.
- **Información excluida:** resultados de recomendaciones, que se calculan bajo demanda y no se almacenan en caché en esta etapa.
- **Tecnología:** Redis 7 como caché distribuida.
- **Ubicación:** `ms-eventos`, como servicio propietario del catálogo.
- **Patrón de lectura:** Cache-Aside. Ante un cache miss, consultar PostgreSQL y cargar el resultado en Redis.
- **Invalidación:** estrategia event-driven ante modificaciones relevantes del catálogo.
- **TTL:** expiración como mecanismo adicional de seguridad, complementaria a la invalidación por eventos.
- **Fuente de verdad:** PostgreSQL. Redis no reemplaza la persistencia ni constituye la fuente de datos autoritativa.

### 10.3 Rangos de TTL

Se establecen los siguientes rangos de TTL según el tipo de dato, ajustados según frecuencia de cambio y sensibilidad a datos desactualizados:

| Tipo de dato | TTL |
|---|---|
| Detalles de eventos | 15–60 minutos |
| Listados y búsquedas | 2–5 minutos |
| Disponibilidad, cupos y precios | 10–30 segundos o sin caché |

Para listados y búsquedas se adopta el TTL fijo de 2 minutos, dentro del rango indicado. La permanencia temporal de eventos que inician durante la vigencia de una entrada queda limitada a su vencimiento natural, según la sección 5.2.

### 10.4 Consistencia e invalidación

La modificación del catálogo y el registro de la notificación de invalidación mediante Transactional Outbox se realizan atómicamente en PostgreSQL, dentro de la misma transacción. La propagación de la invalidación hacia Redis es eventual; los fallos temporales se gestionan mediante reintentos y el TTL funciona como mecanismo complementario de seguridad.

Las modificaciones que requieren invalidación incluyen cambios en atributos que afectan el catálogo público, cambios de pertenencia como publicación y despublicación, y cambios de estado o fecha que hagan entrar o salir a un evento del conjunto público y futuro. La invalidación alcanza los detalles, listados y búsquedas afectados, preservando los flujos existentes de publicación, inicialización de inventario, RabbitMQ y Outbox.

La implementación y el diseño deben contemplar:

- Prevención de pérdida de notificaciones de invalidación.
- Reintentos ante fallos temporales.
- Idempotencia del procesamiento de invalidaciones.
- Control de versiones o mecanismo equivalente para evitar que datos obsoletos vuelvan a cargarse en caché.
- Relación entre invalidación por eventos y TTL de seguridad.

### 10.5 Lineamientos de implementación

- Integrar el soporte de Redis y Cache-Aside en `ms-eventos` manteniendo la compatibilidad de sus contratos existentes.
- Aplicar la política de invalidación y TTL definida para cada tipo de dato.
- Contemplar reintentos, idempotencia y control de versiones según lo especificado.
- Mantener la coherencia con la configuración de servicios, dependencias y pruebas del proyecto.

### 10.6 Directivas para OpenSpec

Al generar los artefactos del change a partir de la SSOT y el código existente:

- `proposal.md`: incluir la estrategia de caché y su implementación como parte del alcance de Etapa II.
- `design.md`: especificar arquitectura, ubicación en `ms-eventos`, Redis 7, Cache-Aside, TTLs, invalidación y garantías de consistencia.
- `specs/`: definir los requisitos verificables del comportamiento de caché, invalidación y consistencia.
- `tasks.md`: generar las tareas concretas de diseño, configuración, implementación y pruebas de la estrategia de caché.

## 11.  Duplicación de taxonomía

Mantener registrada la duplicación entre validaciones Java y restricción `CHECK` de PostgreSQL. No resolverla reestructurando categorías en esta entrega.

No eliminar ni reemplazar los ítems preexistentes del documento de deuda técnica del proyecto al agregar estos puntos.

## 12. Decisiones cerradas

- Change nuevo `etapa-ii-ticketera`.
- Microservicio independiente `ms-recomendaciones`.
- Puerto de `ms-recomendaciones`: `8085`.
- Fuentes de esta versión: historial de compras y catálogo de eventos.
- Preferencias declaradas fuera de esta entrega; deuda técnica explícita.
- Historial consultado por API interna de Ventas.
- `X-Service-Token` para la API interna.
- JWT del cliente validado localmente por Recomendaciones con RS256, clave pública RSA PEM vía `JWT_PUBLIC_KEY`, RSA mínimo 2048 bits, claims `sub`, `exp` y `roles` válidos; sin compartir clases Java con Identidad.
- El endpoint de recomendaciones exige rol `CLIENTE`; JWT ausente/inválido: 401; JWT válido sin `CLIENTE`: 403.
- `sub` identifica al cliente; no aceptar `clientId` arbitrario.
- Servicio `STATELESS`.
- No reenviar JWT del cliente a Ventas; historial interno autenticado exclusivamente mediante `X-Service-Token`.
- Puntuación binaria por categoría, sin frecuencia ni recencia.
- `limit` default 5, rango 1..20; inválidos producen 400.
- `source` distingue `PERSONALIZED` y `FALLBACK`; `historyAvailable` informa si se obtuvo un historial válido de Ventas, conforme a las secciones 4.2 y 5.3.
- DTO de cada recomendación: `eventId`, `name`, `description`, `type`, `participants`, `startsAt` y `location`; no exponer `categoryId` ni puntaje. El frontend navega al detalle utilizando `eventId`.
- Fallback para historial vacío o inválido, falta de coincidencias, fallo de consulta del historial o resolución incompleta, inválida o fallida del batch de categorías.
- Candidatos públicos, publicados y futuros; API pública de Eventos consultada sin JWT de usuario.
- Se acepta la excepción temporal de listados y búsquedas cacheados de Eventos hasta el vencimiento natural de su entrada de 2 minutos; Recomendaciones filtra los candidatos ya iniciados antes del scoring y del ranking, conforme a la sección 5.2.
- Orden fallback `startsAt ASC`, `eventId ASC`.
- Orden personalizado puntaje DESC, `startsAt ASC`, `eventId ASC`.
- Con historial válido, excluir solo los IDs efectivamente devueltos por Ventas, hasta 20, incluso en fallback por categorías; no se garantiza excluir compras anteriores omitidas. Sin historial utilizable no se aplica exclusión. En resultados personalizados, puntaje 0 solo completa el límite si existe al menos una coincidencia de puntaje 1.
- `PERSONALIZED` solo con resolución completa de categorías y al menos un candidato de puntaje 1 cuyo ID no esté en el historial devuelto; en caso contrario `FALLBACK`.
- Catálogo vacío correcto: 200 y lista vacía; si hay menos resultados que `limit`, devolver todos los disponibles.
- Fallo de catálogo no se convierte en fallback; indisponibilidad o HTTP 5xx de Eventos: 503; respuesta remota inválida/inesperada: 502.
- `RestClient` con `SimpleClientHttpRequestFactory` para Eventos; timeout de conexión y lectura de 5 segundos por defecto, configurables independientemente mediante variables propias de Recomendaciones.
- Sin acceso directo a BD/repositorios de otros servicios.
- Preservar los flujos existentes de compra, cierre de ventas, publicación, Outbox y RabbitMQ. Los cambios necesarios para implementar la estrategia de caché e invalidación en `ms-eventos`, definidos en la sección 10, quedan dentro del alcance de Etapa II y no deben alterar esos flujos existentes.
- En Ventas, el nuevo endpoint de historial queda excluido del filtro JWT y se autoriza exclusivamente por `X-Service-Token`, sin cambiar la protección actual del cierre de ventas ni de las demás rutas.
- El entorno de prueba ejecuta los microservicios como procesos Java locales mediante `scripts/servicios-docentes.sh`; Compose raíz solo levanta PostgreSQL y RabbitMQ. Recomendaciones se incorporará como quinto servicio y utilizará el `.env` existente.
- Sin RAG, chatbot, LLM ni precálculo en esta entrega.
