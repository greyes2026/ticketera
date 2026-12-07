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

---

## Mensajes `event.published` sin consumidor activo hasta Etapa II

- **Componente:** `ms-eventos`, `OutboxDeliveryScheduler`, RabbitMQ.
- **Estado:** comportamiento conocido y aceptado para la Etapa I.
- **Origen:** emisión de mensajes `event.published` sin un consumidor habilitado en esta etapa.

### Descripción

`ms-eventos` persiste en la tabla `outbox` los mensajes con `message_type = event.published` y `routing_key = event.published`, dirigidos al exchange `ticketera.publication`.

Durante la Etapa I no existe una cola vinculada mediante un *binding* ni un consumidor activo para ese tópico.

### Comportamiento observado

`OutboxDeliveryScheduler` reintenta el envío y RabbitMQ devuelve los mensajes por falta de enrutamiento (`Returned message but no callback available`). En consecuencia, los registros permanecen con `published = false`.

Este comportamiento no afecta el flujo de inicialización de inventario (`inventory.initialize` / `inventory.initialization.result`) ni los contratos aprobados para la etapa actual.

### Decisión de cierre y retención

Se mantiene la emisión de `event.published` y no se purgan ni eliminan los registros pendientes (`published = false`) de la tabla `outbox`.

La Etapa II podrá recuperar y procesar esos mensajes cuando se habilite el consumidor correspondiente para el sistema de recomendación.

