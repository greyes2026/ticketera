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

## PARC-003 — Umbral operativo de solicitudes incompletas en la bitácora (Tarea 4.4)

* **Estado:** Propuesto (parche MVP, pendiente de aprobación)
* **Tareas asociadas:** `4.4`

* **Desviación explícita del contrato vigente:**
  * `openspec/changes/etapa-i-ticketera-core/contratos-v2.md:435` establece que un `INICIADA` sin `CIERRE` se identifica como incompleto «al superar un umbral configurado holgadamente mayor que el timeout HTTP máximo, con margen para el procesamiento legítimo».
  * Ningún artefacto del change define ese timeout HTTP máximo, y la implementación actual no establece ni verifica un plazo total por solicitud. Por lo tanto, este parche **no** afirma que se cumpla ese requisito: registra una desviación explícita durante el MVP, sin modificar `contratos-v2.md`.

* **Regla acordada:**
  * Bitácora identifica como incompleta una solicitud cuyo `INICIADA` lleva más de **5 minutos** sin un `CIERRE` registrado (`audit.incomplete.threshold`, por defecto `5m`).
  * Esos 5 minutos son un **umbral operativo heurístico del MVP**. No son un timeout HTTP, no limitan la duración de ninguna solicitud y no garantizan que una solicitud haya terminado (ni que siga en curso) al vencer.
  * La identificación solo lee la bitácora: no altera la respuesta HTTP, los eventos persistidos ni el resultado de negocio.

* **Límites parciales verificados y por qué no demuestran un plazo total:**
  * **Conexión del pool (HikariCP):** cada adquisición espera hasta `connectionTimeout` (30 s por defecto, verificado). Una solicitud puede hacer varias adquisiciones en serie, y cada una suma su propia espera.
  * **Sentencias en PostgreSQL:** sin `statement_timeout` configurado, una sentencia bloqueada seguía esperando al cortar la observación. Con un límite activado solo en pruebas se verificó la cancelación (`57014`) y el alcance del `SET LOCAL` de la outbox. Esto no demuestra una espera infinita, pero tampoco una cota.
  * **Lectura de red de PostgreSQL (pgjdbc):** `socketTimeout` es `0` por defecto, sin límite de lectura. Con un límite activado solo en pruebas se verificó el corte (`08006`) y la recuperación del pool.
  * **RabbitMQ:** la conexión TCP tiene 2 s (`spring.rabbitmq.connection-timeout`), la espera del handshake se midió en unos 5 s, la confirmación de publicación directa tiene 5 s (`audit.direct-publish.confirm-timeout`) y el RPC de canal tiene 10 min como valor configurado, sin medir un atasco real.
  * **Cuerpo de la solicitud (Tomcat):** `connectionTimeout` (60 s por defecto, verificado) es un límite de **inactividad**, no total. Con 2 s activados solo en pruebas, un cliente que enviaba un byte antes de cada vencimiento mantuvo abierta la ventana entre `INICIADA` y `CIERRE` hasta que la prueba cortó, a los 6 s aproximadamente. Eso no prueba que la ventana pueda quedar abierta indefinidamente; prueba que este límite no acota la duración total.
  * **Procesamiento y respuesta:** Tomcat no tiene configurado un límite de procesamiento por solicitud, y la escritura de la respuesta hacia un cliente lento no se verificó.
  * Cada uno de estos límites acota un tramo. Ninguna verificación midió el plazo total de una solicitud con varias esperas encadenadas o con fallas combinadas, y varios tramos carecen de límite en la configuración actual. Por eso no se puede derivar un timeout HTTP máximo del cual el umbral sea holgadamente mayor.

* **Consecuencias operativas:**
  * Una solicitud legítima que tarde más que el umbral, o cuyo `CIERRE` llegue con demora a la bitácora, puede generar un aviso (`WARN`) de solicitud incompleta.
  * Si después se confirma en la bitácora el `CIERRE` de una solicitud ya avisada, se registra un único `INFO` de resolución con `correlationId`, `service` y `path`. El cierre se confirma leyendo el evento `CIERRE`; no se deduce de que la solicitud haya dejado de figurar entre las incompletas.
  * La ausencia de `CIERRE` no implica que la operación de negocio haya fallado.

* **Revisión del umbral:**
  * Se revisará cuando Eventos y Entradas/Ventas empiecen a emitir eventos de auditoría, o cuando se adopten límites de producción (pool, base de datos, RabbitMQ, Tomcat o un plazo total por solicitud) que permitan establecer un timeout HTTP máximo.

* **Exclusiones explícitas:**
  * Sin modificación de `contratos-v2.md` ni de su requisito de la línea 435.
  * Sin definición de un timeout HTTP máximo ni de un plazo total por solicitud.
  * Sin cambios en los límites de producción de HikariCP, PostgreSQL, RabbitMQ o Tomcat.
  * Sin cambios en la respuesta HTTP ni en los eventos persistidos a causa de la identificación de incompletas.
