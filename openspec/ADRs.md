# Decisiones y Parches de MVP (`mvp-proposal-test`)

Este archivo registra decisiones puntuales y parches temporales acordados para destrabar la implementación del MVP sin rediseñar el dominio ni alterar anticipadamente los artefactos base del change.

Que un ADR esté aprobado lo hace vinculante en lo acordado, pero no implica que contenga todos los detalles técnicos de implementación; los huecos no resueltos deben tratarse como decisiones de implementación pendientes o reportarse como bloqueo en lugar de inferirse.

## PARC-001 — Normalización y reutilización de participantes (Tarea 2.1)

* **Estado:** Aprobado (parche MVP)
* **Tareas asociadas:** `2.1`
* **Regla acordada:**
  * **Clave de comparación:** aplicar `trim()`, colapsar espacios internos consecutivos en un único espacio y convertir con `toLowerCase(Locale.ROOT)`.
  * **Valor persistido:** guardar el nombre con recorte y colapso de espacios a uno solo, conservando el *casing* original ingresado.
  * **Reutilización:** si ya existe un participante con la misma clave normalizada, reutilizar ese registro y su ID; si no existe, crear uno nuevo.
  * **Integridad en base de datos:** exigir una restricción de unicidad (`UNIQUE`) sobre el valor normalizado persistido en PostgreSQL 16 para evitar duplicados ante inserciones concurrentes. La implementación deberá definir cómo se representa ese valor en PostgreSQL y cómo se mapea con JPA/Hibernate (sin necesidad de resolverlo dentro de este ADR).
* **Exclusiones explícitas:**
  * Sin eliminación/normalización de tildes o diacríticos en este parche.
  * Sin coincidencia difusa (*fuzzy matching*).
  * Sin separación de nombre y apellido.
  * Sin fusión retroactiva de registros preexistentes.

## PARC-002 — Topología y manejo de fallos de DLQ en RabbitMQ (Tareas 2.2 y 3.1)

* **Estado:** Aprobado (parche MVP)
* **Tareas asociadas:** `2.2`, `3.1`
* **Topología acordada:**
  * **Dead Letter Exchange (DLX):** `dlx.mvp.events` (`direct`)
  * **Cola DLQ:** `dlq.mvp.events` (`durable = true`, `auto-delete = false`)
  * **Routing key y binding:** `events.dlq` vinculando `dlx.mvp.events` → `dlq.mvp.events`
* **Manejo de fallos y reintentos:**
  * **Error transitorio:** reintentos acotados; si se agotan, derivar a la DLQ. **Pendiente de definición concreta:** el mecanismo específico de reintentos acotados no está cerrado aquí; no debe ser elegido autónomamente por el agente/Copilot y debe tratarse como decisión de implementación pendiente si se requiere ese detalle.
  * **Error definitivo:** rechazar y derivar directamente a la DLQ.
  * Configurar explícitamente el mecanismo de *dead-letter* en RabbitMQ (no depender solo de `requeue = false` como si fuera una política completa de reintentos).
* **Responsabilidad de configuración:**
  * Parametrizar los valores de topología en configuración (`application.yml` / variables de entorno) con los valores acordados por defecto.
  * Las colas de origen deben configurarse con el DLX y la *routing key* correspondientes para que los mensajes rechazados o fallidos lleguen efectivamente a la DLQ.
  * Cada servicio consumidor debe declarar o utilizar de forma coherente sus colas y argumentos de *dead-letter*.
* **Inspección y reprocesamiento:**
  * Retener los mensajes con error en `dlq.mvp.events` para inspección; el reprocesamiento será manual y controlado.
* **Exclusiones explícitas:**
  * Sin `TTL` escalonado.
  * Sin *sharding* de colas.
  * Sin reprocesamiento automático.
  * Sin políticas avanzadas de recuperación.
