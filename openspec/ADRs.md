# Decisiones y Parches de MVP — Etapa I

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

  Se distinguen dos niveles independientes de reintentos:

  * **Nivel de transporte (AMQP — Listener Entradas/Ventas):**
    * Controla las excepciones no capturadas durante el procesamiento del mensaje.
    * Utiliza el mecanismo nativo de reintentos del listener de Spring AMQP (`spring.rabbitmq.listener.simple.retry.enabled: true`, `max-attempts: 3`).
    * Agotados los intentos, rechaza el mensaje sin reencolado (`basic.reject(requeue=false)`). La derivación efectiva a `dlq.mvp.events` depende de que la cola de origen tenga configurados el DLX y la routing key acordados.
    * Este mecanismo no altera `retryNumber`.

  * **Nivel de dominio (Saga — Publicación en Eventos):**
    * **`REJECTED`:** respuesta funcional válida. Entradas/Ventas persiste el resultado y la respuesta en su outbox dentro de la misma transacción local antes del ACK. Eventos procesa el rechazo como resultado permanente y no consume `retryNumber`.
    * **`TECHNICAL_ERROR`:** respuesta técnica transitoria. Cada resultado `TECHNICAL_ERROR` válido consume como máximo un incremento de `retryNumber` en Eventos, evitando incrementos por respuestas duplicadas, hasta un máximo de tres reintentos automáticos.
    * **`TIMEOUT`:** ausencia de respuesta detectada por Eventos dentro del plazo configurado, contado a partir de la confirmación de publicación y verificación de enrutamiento. Incrementa `retryNumber` en Eventos.
    * **Agotados los tres reintentos lógicos:** Eventos persiste, en una misma transacción local, el estado `ERROR_PUBLICACION` y la copia del último comando en su outbox, con `retryNumber: 3`. Su envío a `dlx.mvp.events` requiere *publisher confirm* y verificación de enrutamiento. Si el envío falla o no tiene ruta, permanece pendiente en la outbox y se reintenta su entrega con los mismos datos, sin reiniciar la inicialización. La DLQ es terminal y no admite reprocesamiento automático.

* **Responsabilidad de configuración:**
  * Parametrizar los valores de topología en configuración (`application.yml` / variables de entorno) con los valores acordados por defecto.
  * Las colas de origen deben configurarse con el DLX y la routing key correspondientes para que los mensajes rechazados o fallidos lleguen efectivamente a la DLQ.
  * Cada servicio consumidor debe declarar o utilizar de forma coherente sus colas y argumentos de *dead-letter*.

* **Inspección y reprocesamiento:**
  * Retener los mensajes con error en `dlq.mvp.events` para inspección; el reprocesamiento será manual y controlado.

* **Exclusiones explícitas:**
  * Sin `TTL` escalonado.
  * Sin *sharding* de colas.
  * Sin reprocesamiento automático.
  * Sin políticas avanzadas de recuperación.
