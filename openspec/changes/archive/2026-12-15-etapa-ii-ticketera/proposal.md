# Proposal

## Why

La Etapa II incorpora recomendaciones personalizadas de eventos para clientes autenticados y una caché operativa del catálogo público en `ms-eventos`. Estas capacidades deben mantenerse desacopladas del flujo principal y conservar compras, cierre de ventas, publicación e inventario existentes.

## What Changes

- Agregar el microservicio independiente `ms-recomendaciones`, ejecutado como quinto proceso Java local en el puerto `8085`, con configuración propia e incorporación a `scripts/servicios-docentes.sh` mediante el `.env` existente.
- Implementar en `ms-recomendaciones` validación local de JWT RS256 y autorización exclusiva para el rol `CLIENTE`, obteniendo `clientId` únicamente de `sub`.
- Consultar el historial de eventos adquiridos mediante `GET /api/v1/internal/clients/{clientId}/purchased-events` en `ms-ventas`, enviando `X-Service-Token` y sin reenviar el JWT del cliente.
- Exponer desde `ms-ventas` hasta `maxEvents` identificadores únicos de eventos, realizando internamente la paginación y deduplicación por compras sin cargar entidades completas ni su colección EAGER de tickets.
- Consultar el catálogo público de `ms-eventos` desde `ms-recomendaciones` mediante HTTP sin acoplar clases, repositorios ni bases de datos internas.
- Aplicar puntuación determinista por coincidencia de categoría y devolver recomendaciones personalizadas o fallback explícito según las reglas funcionales cerradas.
- Implementar Redis 7 en `ms-eventos` con patrón Cache-Aside para consultas del catálogo público.
- Aplicar TTLs diferenciados por tipo de dato: detalles entre 15 y 60 minutos, listados y búsquedas entre 2 y 5 minutos, y disponibilidad/cupos/precios entre 10 y 30 segundos o sin caché.
- Implementar invalidación event-driven del catálogo y evaluar y aplicar Transactional Outbox para registrar las notificaciones de invalidación dentro de la misma transacción que modifica los datos del catálogo, sin alterar los flujos actuales de publicación, activación, cierre de ventas o inventario.
- Incorporar reintentos e idempotencia a la entrega de invalidaciones y mecanismos de consistencia que impidan que datos obsoletos vuelvan a cargarse tras cambios confirmados.
- Cubrir con pruebas la exposición de `description` en el listado público de `ms-eventos`.

## Capabilities

### New Capabilities

- `event-recommendations`: recomendaciones opcionales de eventos para clientes autenticados, calculadas a partir del historial de compras y del catálogo público, con fallback ante historial vacío o falla de `ms-ventas`.
- `event-catalog-cache`: caché operativa del catálogo público en `ms-eventos`, con Redis 7, Cache-Aside, TTL por tipo de dato e invalidación consistente mediante eventos, evaluando y aplicando Transactional Outbox.

### Modified Capabilities

- `sales-inventory`: incorpora un endpoint interno para consultar eventos adquiridos por un cliente, devolviendo hasta `maxEvents` identificadores únicos. La paginación y deduplicación se realizan internamente en `ms-ventas`.

## Impact

### Sistemas afectados

- Nuevo proyecto Maven `ms-recomendaciones`.
- `ms-ventas`: endpoint interno de historial y consulta proyectada de compras.
- `ms-recomendaciones`: clientes HTTP de integración para consultar historial y catálogo sin compartir clases internas.
- `ms-eventos`: Redis 7, caché del catálogo público e invalidación mediante eventos, evaluando y aplicando Transactional Outbox, preservando contratos y flujos existentes.
- `scripts/servicios-docentes.sh` y `.env`: ejecución local del quinto servicio y configuración de puertos, URLs, credenciales y timeouts.
- `docker-compose.yml` raíz: únicamente PostgreSQL y RabbitMQ; Redis 7 no se incorpora al Compose raíz.
- Pruebas unitarias, de seguridad, de integración HTTP y de consistencia de caché.

### APIs

- Nueva: `GET /api/v1/recommendations`, protegida por JWT y rol `CLIENTE`.
- Nueva: `POST /api/v1/internal/events/categories` de `ms-eventos`, consumida por `ms-recomendaciones` para resolver las categorías de los eventos del historial de compras para la personalización de recomendaciones y protegida exclusivamente por `X-Service-Token`.
- Consumida: `GET /api/v1/events?page={page}&size={size}` de `ms-eventos`, sin enviar el JWT del cliente.

### Alcance operativo

- `ms-eventos` continúa siendo propietario del catálogo y conserva PostgreSQL como fuente de verdad.
- Implementar en `ms-ventas` el endpoint interno `GET /api/v1/internal/clients/{clientId}/purchased-events`, requerido por `ms-recomendaciones` para obtener el historial de eventos adquiridos. El alcance incluye consulta paginada de compras, deduplicación de `eventId` conservando la compra más reciente, límite configurable mediante `maxEvents` y autorización exclusiva mediante `X-Service-Token`, conforme a `sales-inventory/spec.md`.
- Redis no reemplaza PostgreSQL ni la persistencia de inventario, compras o publicación.
- La indisponibilidad de `ms-recomendaciones` no bloquea navegación ni compras.
- La falla de `ms-ventas` produce fallback explícito; no se interpreta como ausencia de compras.
- `limit` inválido en `ms-recomendaciones` responde `400`; JWT ausente o inválido responde `401`; JWT válido sin rol `CLIENTE` responde `403`.
- Ante indisponibilidad o error HTTP `5xx` del catálogo de `ms-eventos`, `ms-recomendaciones` responde `503`; no se convierte en fallback.
- Ante una respuesta remota inválida o inesperada del catálogo de `ms-eventos`, `ms-recomendaciones` responde `502`; no se convierte en fallback.


### Fuera de alcance

- Preferencias declaradas en `ms-identidad`; no se modifica `ms-identidad`.
- Base de datos propia, persistencia de estados, réplica del catálogo, réplica del historial, precálculo, caché propia, mensajería o Outbox en `ms-recomendaciones`.
- RAG, chatbot o LLM.
- Deuda técnica pendiente: duplicación de la taxonomía entre las validaciones Java y la restricción `CHECK` de PostgreSQL.
- Modificación unilateral del orden propietario del catálogo de `ms-eventos`, que conserva `startsAt ASC` sin desempate secundario.
