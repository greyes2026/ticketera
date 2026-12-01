# Deuda técnica conocida

## Tarea 2.2 — Control de envíos pendientes del Outbox

- **Componente:** `ms-eventos`, `OutboxDeliveryScheduler`.
- **Estado:** limitación conocida del MVP.
- **Origen:** implementación del mecanismo de protección contra envíos duplicados mediante el conjunto `inFlight`.

### Descripción

El scheduler registra en `inFlight` los identificadores de los mensajes Outbox que están esperando confirmación de RabbitMQ. El identificador se libera cuando se recibe una confirmación, un rechazo, un mensaje devuelto o se produce un error durante el envío o su procesamiento.

Actualmente, los identificadores no tienen un vencimiento asociado.

### Limitación

Si una confirmación de RabbitMQ queda pendiente indefinidamente y no se produce ningún error, el identificador permanece en `inFlight` mientras la instancia de `ms-eventos` continúe ejecutándose.

En consecuencia, los siguientes ciclos del scheduler omiten ese mensaje y no vuelven a enviarlo.

La protección implementada es local a cada instancia y no coordina envíos entre varias instancias del servicio.

### Impacto y alcance

Es una limitación técnica conocida, no bloqueante para el alcance actual del MVP.

No modifica el contrato de publicación ni las reglas funcionales acordadas para la Tarea 2.2.

### Posible evolución

Incorporar un mecanismo de vencimiento de los envíos pendientes y recuperación controlada, contemplando la posibilidad de que RabbitMQ haya recibido el mensaje aunque su confirmación no haya llegado al servicio.

La evolución deberá preservar la deduplicación y la idempotencia del procesamiento.
