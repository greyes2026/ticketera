# Deuda técnica conocida

## 1. Control de envíos pendientes del Outbox — `ms-eventos`

### Problema

El mecanismo `inFlight` mantiene en memoria los identificadores de mensajes pendientes de confirmación de RabbitMQ sin un mecanismo de expiración que los libere automáticamente ni coordinación entre múltiples réplicas del servicio.

### Impacto

Ante la pérdida de una confirmación del broker, el identificador permanece bloqueado durante el ciclo de vida de la instancia. En despliegues horizontales, el control local no garantiza exclusión global.

### Acción propuesta

Incorporar un mecanismo de expiración temporal (TTL) para las entradas `inFlight` y evaluar coordinación distribuida en escenarios multi-instancia.

### Estado

Limitación conocida y aceptada para el alcance del MVP (despliegue de instancia única).

***

## 2. Política de excepciones y reintentos en inicialización de inventario — `ms-eventos` / `ms-ventas`

### Problema

La clasificación actual de excepciones durante la inicialización de inventario no distingue de forma exhaustiva todos los errores técnicos transitorios de los rechazos definitivos.

### Impacto

Determinados fallos transitorios podrían tratarse como errores no recuperables sin agotar la política de reintentos. La validación integral del escenario de agotamiento de reintentos y derivación a la DLQ quedó pendiente para una fase posterior de pruebas de resiliencia.

### Acción propuesta

Refinar la taxonomía de excepciones reintentables y completar las pruebas de integración sobre la DLQ.

### Estado
Pendiente de refinamiento y validación de resiliencia.

***

##  3. Alineación de longitud de rutas en auditoría — `ms-identidad` / `ms-bitacora`

### Problema

Existe una discrepancia en la longitud máxima admitida para el campo de ruta entre el contrato `contratos-v2.md`, la validación del consumidor y el esquema de persistencia en `ms-bitacora`.

### Impacto

Las rutas que exceden el límite de persistencia pueden ser rechazadas. Esto puede provocar reintentos indefinidos desde el emisor cuando no se recibe la confirmación de aplicación o pérdida de eventos cuando opera el mecanismo de publicación alternativa (*fallback*).

### Acción propuesta

Alinear la restricción de longitud entre `contratos-v2.md`, las reglas de validación y la columna correspondiente en la BD.

### Estado

Identificado; pendiente de alineación del contrato, la validación y el esquema de persistencia.

***

##  4. Evolución del modelo de Identidad: Alta directa de organizadores — `ms-identidad`

### Problema

El flujo actual requiere registrar al usuario con rol `CLIENTE` y asignar posteriormente el rol `EVENT_OWNER` mediante una operación administrativa, al no existir un endpoint de registro específico para organizadores.

### Impacto

El alta requiere dos pasos y una intervención administrativa, lo que añade fricción operativa si se desea habilitar el autorregistro de organizadores en el futuro.

### Acción propuesta

Diseñar un flujo dedicado de solicitud y alta de organizadores, manteniendo compatibilidad con el modelo de roles vigente.

### Estado

Decisión de diseño aceptada para el MVP; no constituye un incumplimiento del contrato actual.