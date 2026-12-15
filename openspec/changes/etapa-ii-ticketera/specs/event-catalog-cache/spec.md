# Spec Delta

## Purpose

Optimiza las consultas del catálogo público de eventos mediante una caché en `ms-eventos`, manteniendo PostgreSQL como fuente de verdad y la coherencia ante cambios confirmados.

## ADDED Requirements

### Requirement: Caché del catálogo público
`ms-eventos` SHALL cachear el catálogo público mediante Redis 7 con patrón Cache-Aside, manteniendo PostgreSQL como fuente autoritativa. El alcance actual de esta caché SHALL limitarse al listado público (`GET /api/v1/events`) y al detalle público (`GET /api/v1/events/{eventId}`).

#### Scenario: Consultas públicas cubiertas por la caché
- **WHEN** se consulta el listado público o el detalle público del catálogo
- **THEN** la consulta utiliza la caché del catálogo conforme a los requisitos de esta spec

#### Scenario: Lectura con entrada vigente
- **WHEN** una consulta pública del catálogo encuentra una entrada vigente en caché
- **THEN** devuelve el resultado cacheado sin reemplazar PostgreSQL como fuente de verdad

#### Scenario: Lectura con ausencia de entrada
- **WHEN** una consulta pública del catálogo no encuentra una entrada vigente en caché
- **THEN** obtiene el resultado desde PostgreSQL y carga el resultado en la caché

#### Scenario: Datos excluidos de la caché del catálogo
- **WHEN** se calcula una respuesta de recomendaciones o se consulta información ajena al catálogo público
- **THEN** el resultado no se almacena en esta caché

### Requirement: Expiración por tipo de dato
Las entradas cacheadas SHALL expirar dentro del rango definido para su tipo; el TTL complementa la invalidación por eventos y no la reemplaza.

#### Scenario: Detalle de evento
- **WHEN** se almacena en caché un detalle de evento
- **THEN** su TTL está entre 15 y 60 minutos

#### Scenario: Listado público
- **WHEN** se almacena en caché un listado público del catálogo
- **THEN** su TTL fijo es de 2 minutos

#### Scenario: Evento que inicia durante la vigencia de la entrada
- **WHEN** un evento incluido en un listado público cacheado alcanza su `startsAt` mientras la entrada está vigente
- **THEN** se acepta que permanezca visible únicamente hasta el vencimiento natural de esa entrada de 2 minutos, sin extender su vigencia ni sumar otros 2 minutos después de vencer

#### Scenario: Consulta después del vencimiento
- **WHEN** una consulta del listado público no encuentra una entrada vigente tras el vencimiento de la entrada anterior
- **THEN** el resultado se reconstruye desde PostgreSQL aplicando el filtro de eventos futuros, sin utilizar la entrada vencida
- **AND** no se agregan mecanismos adicionales de caducidad temporal en `ms-eventos`

#### Scenario: Disponibilidad, cupos o precios
- **WHEN** se almacena en caché disponibilidad, cupos o precios
- **THEN** su TTL está entre 10 y 30 segundos, o ese dato se mantiene sin caché

### Requirement: Invalidación de cambios confirmados
Las modificaciones confirmadas que afectan el catálogo SHALL generar invalidaciones event-driven, registradas mediante Transactional Outbox atómicamente con la modificación en una misma transacción de PostgreSQL. La propagación hacia Redis SHALL ser eventual, sin exigir invalidación inmediata.

#### Scenario: Cambio confirmado del catálogo
- **WHEN** se confirma un cambio de atributos que afecta el catálogo público, una publicación o despublicación, o un cambio de estado o fecha que hace entrar o salir a un evento del conjunto público y futuro
- **THEN** la modificación y el registro de la notificación de invalidación se confirman atómicamente en la misma transacción de PostgreSQL
- **AND** la invalidación se propaga eventualmente a las entradas afectadas de detalles y listados públicos en Redis

#### Scenario: Transacción de modificación fallida
- **WHEN** no se confirma la transacción que modifica el catálogo
- **THEN** no queda confirmada una notificación de invalidación para ese cambio

#### Scenario: Publicación e inicialización de inventario existentes
- **WHEN** se ejecutan los flujos existentes de publicación e inicialización de inventario basados en RabbitMQ y Outbox
- **THEN** la invalidación del catálogo no altera su comportamiento, sus responsabilidades ni sus contratos

#### Scenario: Contratos de consulta existentes
- **WHEN** un consumidor utiliza los contratos existentes de consulta del catálogo
- **THEN** la estrategia de caché conserva la compatibilidad de esos contratos, con la excepción temporal explícita para el listado público indicada en el requisito de expiración

### Requirement: Entrega confiable e idempotente de invalidaciones
El procesamiento de invalidaciones SHALL tolerar fallos temporales mediante reintentos, procesar reentregas de forma idempotente y evitar que datos obsoletos vuelvan a cargarse en caché tras cambios confirmados.

#### Scenario: Fallo temporal al entregar invalidación
- **WHEN** una notificación de invalidación no puede procesarse por un fallo temporal
- **THEN** el sistema reintenta su entrega sin perder la notificación confirmada

#### Scenario: Reentrega de una invalidación
- **WHEN** se procesa más de una vez la misma invalidación
- **THEN** el procesamiento es idempotente y no produce un estado de caché incorrecto

#### Scenario: Recarga concurrente con cambio confirmado
- **WHEN** una lectura concurrente intenta cargar en caché datos obsoletos después de confirmarse un cambio del catálogo
- **THEN** el control de versiones o mecanismo equivalente impide que esos datos obsoletos queden nuevamente disponibles como vigentes

#### Scenario: Expiración complementaria
- **WHEN** una entrada no se invalida mediante notificación
- **THEN** su TTL limita el tiempo durante el cual puede permanecer en caché
