# Contratos v2 — Intercambios entre microservicios

Referencia de trabajo para Etapa I. Los requisitos funcionales completos siguen en OpenSpec.

## Convenciones acordadas

- Los nombres de campos de los mensajes se escriben en inglés.
- Las fechas y horas del evento usan ISO 8601 con desplazamiento UTC exacto `-03:00`.
- Los precios en ARS son cadenas decimales con dos posiciones, por ejemplo `"45000.00"`.
- Los identificadores de los ejemplos son ilustrativos.
- Los servicios protegidos validan localmente un JWT RS256. Identidad emite `sub` con el ID del usuario, `roles` y `exp` con vencimiento a 30 minutos. Los roles son `CLIENTE`, `EVENT_OWNER` y `ADMINISTRADOR`.
- No se comparten tablas entre servicios. El `correlationId` del proceso de publicación es distinto del identificador de cada solicitud HTTP de bitácora.

### Confirmación de publicaciones RabbitMQ

Además de esperar publisher confirm, el emisor verifica que el mensaje se enrute a la cola prevista mediante el mecanismo de devolución de RabbitMQ. Un mensaje devuelto por no tener ruta no se considera entregado, aunque RabbitMQ confirme su publicación. El confirm tampoco acredita que el consumidor haya procesado o persistido el mensaje.

## 1. Publicación e inicialización

### Topología RabbitMQ para publicación

Se utiliza un único exchange de tipo `direct`:

- **Exchange:** `ticketera.publication`

| Flujo | Routing key | Cola | Binding |
|---|---|---|---|
| Comando de inicialización: Eventos → Entradas/Ventas | `inventory.initialize` | `sales.inventory.initialize` | `sales.inventory.initialize` ← `inventory.initialize` |
| Resultado de inicialización: Entradas/Ventas → Eventos | `inventory.initialization.result` | `events.inventory.initialization.result` | `events.inventory.initialization.result` ← `inventory.initialization.result` |
| Comando de activación de ventas: Eventos → Entradas/Ventas | `event.published` | `sales.event.published` | `sales.event.published` ← `event.published` |
| Resultado de activación: Entradas/Ventas → Eventos | `sales.activation.result` | `events.sales.activation.result` | `events.sales.activation.result` ← `sales.activation.result` |

Los detalles de configuración fina del broker, como TTL y QoS/prefetch, se resuelven durante la implementación y no forman parte de este cierre de direccionamiento. La topología de DLQ definida para el flujo de inicialización se mantiene para ese flujo. Los reenvíos automáticos de activación se gestionan desde Eventos mediante su outbox y no requieren una DLQ adicional.

### Comando de inicialización

**Emisor:** Eventos. **Receptor:** Entradas/Ventas. **Medio:** RabbitMQ.

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "attemptId": "att-001",
  "correlationId": "pub-001",
  "retryNumber": 0,
  "event": {
    "name": "Concierto de prueba",
    "startsAt": "2026-12-15T21:00:00-03:00",
    "location": "Estadio de ejemplo, Córdoba"
  },
  "zones": [
    {
      "zoneId": "PLATEA",
      "priceARS": "45000.00",
      "type": "NUMBERED",
      "seatNumbers": [15, 16, 17]
    },
    {
      "zoneId": "CAMPO",
      "priceARS": "30000.00",
      "type": "UNNUMBERED",
      "capacity": 500
    }
  ]
}
```

`eventId + configurationVersion` identifica la inicialización. El `attemptId` identifica la serie del intento lógico; `correlationId` identifica el proceso de publicación de esa versión. `retryNumber` es un entero que controla Eventos: `0` corresponde al envío inicial y `1`, `2` y `3` a los reintentos lógicos automáticos. `REJECTED` es permanente y no se reintenta; `TECHNICAL_ERROR` es transitorio. También es transitorio que no llegue una respuesta dentro del timeout configurable, contado solo después de confirmar el envío y verificar su enrutamiento. Para un `retryNumber` menor que `3`, cada error o timeout puede avanzar el contador una sola vez; una falla en `retryNumber: 3` no abre otro reintento.

Entradas/Ventas valida la unicidad operativa de la oferta al procesar el comando: cada `zoneId` debe ser único dentro del evento y la combinación de zona y número de asiento identifica un único asiento. Si la configuración contiene zonas duplicadas o números de asiento repetidos dentro de la misma zona, responde `REJECTED / INVALID_CONFIGURATION`. Eventos conserva la configuración en `ERROR_PUBLICACION`. Eventos rechaza sincrónicamente los números de asiento duplicados al crear o editar el borrador; los `zoneId` duplicados no se rechazan sincrónicamente en esas operaciones. Un comando de inicialización cuya lista `zones` está vacía también se rechaza con `REJECTED / INVALID_CONFIGURATION`. Se permite iniciar la publicación del borrador sin zonas; Entradas/Ventas puede rechazar asincrónicamente la inicialización y Eventos pasa el evento a `ERROR_PUBLICACION` para corregir su oferta.

Las reentregas de RabbitMQ y los reenvíos del outbox conservan el mismo `attemptId` y `retryNumber`; no consumen reintentos lógicos. Un mensaje sin publisher confirm o devuelto por falta de ruta permanece pendiente en el outbox y se reenvía con esos mismos valores. Un asiento se identifica por zona y número dentro del evento y la versión; la cantidad numerada se deriva de la lista.

### Resultado de inicialización

**Emisor:** Entradas/Ventas. **Receptor:** Eventos. **Medio:** RabbitMQ.

**`SUCCESS`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "attemptId": "att-001",
  "correlationId": "pub-001",
  "retryNumber": 0,
  "status": "SUCCESS",
  "reason": null,
  "message": null
}
```

**`REJECTED / INVALID_CONFIGURATION`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "attemptId": "att-001",
  "correlationId": "pub-001",
  "retryNumber": 0,
  "status": "REJECTED",
  "reason": "INVALID_CONFIGURATION",
  "message": "La configuración del inventario no es válida."
}
```

**`REJECTED / OBSOLETE_VERSION`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "attemptId": "att-001",
  "correlationId": "pub-001",
  "retryNumber": 0,
  "status": "REJECTED",
  "reason": "OBSOLETE_VERSION",
  "message": "Existe una versión posterior vigente."
}
```

**`REJECTED / EXISTING_SALES`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 2,
  "attemptId": "att-002",
  "correlationId": "pub-002",
  "retryNumber": 0,
  "status": "REJECTED",
  "reason": "EXISTING_SALES",
  "message": "El evento ya tiene ventas registradas."
}
```

**`TECHNICAL_ERROR / PROCESSING_ERROR`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "attemptId": "att-001",
  "correlationId": "pub-001",
  "retryNumber": 0,
  "status": "TECHNICAL_ERROR",
  "reason": "PROCESSING_ERROR",
  "message": "No fue posible completar el procesamiento."
}
```

| `status` | `reason` | `message` |
|---|---|---|
| `SUCCESS` | `null` | `null` |
| `REJECTED` | Código obligatorio | Descripción o `null` |
| `TECHNICAL_ERROR` | Código obligatorio | Descripción o `null` |

`reason` y `message` siempre están presentes. Los ejemplos muestran los códigos acordados para configuración inválida, versión obsoleta, ventas existentes y error técnico. La respuesta devuelve exactamente el `retryNumber` recibido en el comando.

- Eventos correlaciona cada resultado con evento, versión, `attemptId` y `retryNumber`, y procesa cada combinación una sola vez. Un `TECHNICAL_ERROR` inicia un reintento lógico automático si queda presupuesto; `REJECTED` no. Una respuesta tardía de error o duplicada para un `retryNumber` ya resuelto no consume otro reintento.
- Si no llega una respuesta dentro del timeout configurado después de que el comando fue confirmado y enrutado, Eventos consume un reintento lógico con el mismo `attemptId` y el siguiente `retryNumber`. El timeout no demuestra que Entradas/Ventas no haya procesado el comando.
- Eventos acepta un `SUCCESS` tardío de la versión y el `attemptId` vigentes, aunque haya vencido el timeout o se hayan agotado los reintentos y el comando esté en la DLQ. Ese resultado confirma únicamente la inicialización: Eventos inicia entonces el ciclo de activación de ventas y mantiene `PENDIENTE_PUBLICACION`; no cambia todavía el evento a `PUBLICADO`. Duplicados no repiten efectos; resultados de otra versión o de un `attemptId` reemplazado por un reintento manual se ignoran.
- La inicialización es íntegra. Una versión nueva sin ventas sustituye la configuración operativa; si no puede aplicarse íntegramente, conserva la anterior. Con ventas se rechaza sin modificar inventario ni compras.
- Una inicialización exitosa no se repite: Entradas/Ventas devuelve su resultado histórico con el `attemptId` recibido. Una versión anterior no se reactiva. Los rechazos permanentes registrados se devuelven sin reevaluación; un error transitorio no es resultado definitivo de la versión.
- Entradas/Ventas persiste el resultado, los cambios de inventario que correspondan y el mensaje de respuesta en su outbox en una misma transacción local antes de confirmar el consumo del comando. Si el envío de la respuesta no se confirma, se reintenta desde la outbox. Una reentrega recupera el resultado persistido sin duplicar efectos.
- El reintento manual conserva evento, versión y correlación, pero inicia un nuevo `attemptId` con `retryNumber: 0`, y solo está permitido tras agotar los reintentos automáticos por fallos transitorios. Un `REJECTED` permanente no admite reintentar la misma versión: requiere volver a `BORRADOR`, corregir y publicar una versión nueva. Si la inicialización ya fue exitosa, Entradas/Ventas devuelve el éxito histórico asociado al nuevo intento, sin repetir sus efectos.
- Agotados los tres reintentos automáticos por errores transitorios o timeout, Eventos persiste en una misma transacción local el estado `ERROR_PUBLICACION` y la copia del último comando a enviar a la DLQ, con `retryNumber: 3` y sus identificadores. El envío a la DLQ requiere publisher confirm y verificación de enrutamiento. Si no se confirma o no tiene ruta, la copia permanece pendiente en la outbox y se reintenta su entrega con los mismos datos; este reenvío no inicia ni procesa de nuevo la inicialización. La DLQ es terminal para el procesamiento automático del comando y no se reprocesa automáticamente; una recuperación se solicita mediante el reintento manual. Si el último resultado fue `TECHNICAL_ERROR`, el motivo es `PROCESSING_ERROR`; si el último envío agotó el timeout sin respuesta, es `PUBLICATION_UNCONFIRMED`.

### Consulta del estado de publicación

`GET /api/v1/events/{eventId}/publication-status` informa dos niveles de lectura, que no deben interpretarse como datos contradictorios:

- `status`, `reason` y `message` representan el **estado general de la publicación**. `status` admite `BORRADOR`, `PENDIENTE_PUBLICACION`, `PUBLICADO` y `ERROR_PUBLICACION`. La publicación permanece `PENDIENTE_PUBLICACION` mientras se ejecuta la activación; solo pasa a `PUBLICADO` después de recibir un `SUCCESS` válido de esa etapa, y pasa a `ERROR_PUBLICACION` cuando la activación falla o agota sus reintentos.
- `activationStatus`, `activationReason` y `activationMessage` representan el **resultado específico de la etapa de activación**. `activationStatus` admite `PENDING`, `SUCCESS`, `REJECTED` o `null` cuando la etapa todavía no comenzó.

Si la activación falla y el estado global pasa a `ERROR_PUBLICACION`, es esperable que ambos niveles expresen la misma causa: `reason`/`message` describen el cierre global de la publicación y `activationReason`/`activationMessage` detallan el resultado de la etapa que lo provocó. No son duplicaciones inconsistentes, sino perspectivas distintas del mismo fallo.

Para un evento en `BORRADOR` que nunca inició una publicación, responde HTTP `200`:

```json
{
  "eventId": "evt-001",
  "configurationVersion": null,
  "status": "BORRADOR",
  "reason": null,
  "message": null,
  "activationStatus": null,
  "activationReason": null,
  "activationMessage": null
}
```

Mientras se inicializa el inventario, y también mientras se espera la activación de ventas, responde `PENDIENTE_PUBLICACION`. Un `SUCCESS` de inicialización no cambia el estado global a `PUBLICADO`: inicia el comando de activación y deja los campos de activación en estado pendiente.

Si se agotan los reenvíos de activación sin recibir una respuesta válida, responde HTTP `200`:

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "status": "ERROR_PUBLICACION",
  "reason": "PUBLICATION_UNCONFIRMED",
  "message": "No se pudo confirmar la activación de ventas. Podés reintentar sin modificar la configuración.",
  "activationStatus": "PENDING",
  "activationReason": "PUBLICATION_UNCONFIRMED",
  "activationMessage": "No se recibió una confirmación de activación dentro del límite de reintentos."
}
```

`PUBLICATION_UNCONFIRMED` es un motivo generado por Eventos: el resultado es incierto y no demuestra que Entradas/Ventas no haya habilitado las ventas. Si luego llega un `SUCCESS` válido del ciclo de activación vigente, Eventos cambia el estado global a `PUBLICADO`. Una respuesta perteneciente a otro `activationAttemptId` o a otra versión se ignora.

Si la activación termina con un rechazo permanente, el estado global es `ERROR_PUBLICACION`, `activationStatus` es `REJECTED` y los campos de motivo y mensaje describen el rechazo. No se reintenta automáticamente un rechazo de negocio. Para corregir la causa se debe devolver el evento a `BORRADOR`, corregir su configuración y publicar una nueva versión.

Si el evento vuelve explícitamente a `BORRADOR` tras una acción de corrección, o como resultado de una despublicación confirmada, la consulta responde HTTP `200` con la última versión para la que se inició una publicación. La versión es histórica: no indica que siga publicada ni que represente necesariamente la oferta en edición.

`GET /api/v1/events/{eventId}/publication-status` requiere autenticación y está disponible para el propietario del evento o un Administrador. Un usuario sin permiso recibe el mismo `404 EVENT_NOT_FOUND` que para un evento inexistente, sin revelar si el evento existe.

### Comando de activación de ventas

**Emisor:** Eventos. **Receptor:** Entradas/Ventas. **Medio:** RabbitMQ.

El mensaje `event.published` solicita habilitar las ventas para una versión cuyo inventario ya fue inicializado exitosamente. No es una notificación de que la publicación ya se completó.

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "activationAttemptId": "act-001",
  "correlationId": "pub-001",
  "activationRetryNumber": 0
}
```

`activationAttemptId` identifica el ciclo lógico de activación. `activationRetryNumber` es un entero controlado por Eventos: `0` corresponde al envío inicial y `1`, `2` y `3` a los reenvíos automáticos. Los reenvíos automáticos conservan el mismo `activationAttemptId`. Eventos incrementa `activationRetryNumber` únicamente al persistir y encolar un nuevo reenvío; los reenvíos de la outbox y las reentregas de RabbitMQ no consumen reintentos. El timeout se cuenta solo después de confirmar el envío y verificar su enrutamiento.

Entradas/Ventas procesa la activación idempotentemente por `eventId` y `configurationVersion`. Si la versión operativa coincide y las ventas ya están habilitadas, responde `SUCCESS` sin repetir efectos. Si el inventario no existe, está cerrado, o la versión solicitada es obsoleta o no es la operativa, responde `REJECTED` con un motivo. Una versión obsoleta nunca modifica la versión operativa. Los rechazos son permanentes para esa versión. Una excepción técnica no se convierte en un resultado de negocio: el consumidor no confirma el mensaje y permite la reentrega/reintento de RabbitMQ.

### Resultado de activación de ventas

**Emisor:** Entradas/Ventas. **Receptor:** Eventos. **Medio:** RabbitMQ.

**`SUCCESS`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "activationAttemptId": "act-001",
  "correlationId": "pub-001",
  "activationRetryNumber": 0,
  "status": "SUCCESS",
  "reason": null,
  "message": null
}
```

**`REJECTED / INVENTORY_NOT_FOUND`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "activationAttemptId": "act-001",
  "correlationId": "pub-001",
  "activationRetryNumber": 0,
  "status": "REJECTED",
  "reason": "INVENTORY_NOT_FOUND",
  "message": "No existe inventario inicializado para la versión solicitada."
}
```

**`REJECTED / CONFIGURATION_VERSION_MISMATCH`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "activationAttemptId": "act-001",
  "correlationId": "pub-001",
  "activationRetryNumber": 0,
  "status": "REJECTED",
  "reason": "CONFIGURATION_VERSION_MISMATCH",
  "message": "La versión solicitada no es la versión operativa."
}
```

**`REJECTED / INVENTORY_CLOSED`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "activationAttemptId": "act-001",
  "correlationId": "pub-001",
  "activationRetryNumber": 0,
  "status": "REJECTED",
  "reason": "INVENTORY_CLOSED",
  "message": "El inventario de la versión solicitada está cerrado."
}
```

**`REJECTED / OBSOLETE_VERSION`**

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "activationAttemptId": "act-001",
  "correlationId": "pub-001",
  "activationRetryNumber": 0,
  "status": "REJECTED",
  "reason": "OBSOLETE_VERSION",
  "message": "Existe una versión posterior vigente."
}
```

| `status` | `reason` | `message` |
|---|---|---|
| `SUCCESS` | `null` | `null` |
| `REJECTED` | Código obligatorio | Descripción o `null` |

`reason` y `message` siempre están presentes. Entradas/Ventas devuelve exactamente el `activationRetryNumber` recibido en el comando.

Entradas/Ventas realiza en una misma transacción local la habilitación de ventas (`salesEnabled = true`) y la persistencia del resultado en su outbox. Solo confirma el consumo del comando después de confirmar esa transacción. Si falla el procesamiento por un error técnico, no confirma el mensaje; la reentrega no debe duplicar efectos. El envío del resultado se realiza desde la outbox y se reintenta hasta obtener publisher confirm y verificar el enrutamiento.

Eventos correlaciona cada resultado por `eventId`, `configurationVersion` y `activationAttemptId`. Solo acepta resultados del ciclo de activación vigente. Los duplicados no repiten efectos; las respuestas de otra versión o de un `activationAttemptId` reemplazado por un reintento manual se ignoran. Una respuesta tardía `SUCCESS` del ciclo vigente puede completar la publicación aunque hayan vencido los timeouts o se hayan agotado los reenvíos automáticos. Al recibir un `SUCCESS` válido, Eventos persiste de forma consistente el estado `PUBLICADO` y deja de considerar pendiente la publicación. Hasta ese momento el evento no es visible en el catálogo público y las ventas no se consideran habilitadas desde la perspectiva de Eventos.

Si no llega un resultado dentro del timeout configurable después de confirmar el envío y verificar su enrutamiento, Eventos persiste y encola un reenvío con el mismo `activationAttemptId` y el siguiente `activationRetryNumber`. Puede realizar hasta tres reenvíos automáticos (`activationRetryNumber` de `1` a `3`). Agotado ese presupuesto sin un resultado válido, registra `ERROR_PUBLICACION` con `PUBLICATION_UNCONFIRMED`. El reenvío de la outbox conserva el mismo comando y no consume otro reintento. No se agrega una DLQ para este ciclo: el control de reenvíos y su límite pertenecen a Eventos.

Un resultado `REJECTED` es permanente para esa versión y no inicia reenvíos automáticos. Eventos conserva el motivo y el mensaje; la corrección requiere volver a `BORRADOR` y publicar una nueva versión.

## 2. Cierre efectivo de ventas

**Emisor:** Eventos. **Receptor:** Entradas/Ventas. **Medio:** HTTP interno.

Eventos verifica que quien solicita sea el propietario o un Administrador. Entradas/Ventas valida la firma y el vencimiento del JWT, el rol `EVENT_OWNER` o `ADMINISTRADOR` y la credencial de servicio. La misma credencial se configura por entorno en ambos servicios; no se incluye en el repositorio ni en registros.

```http
POST /api/v1/internal/events/evt-001/sales-close
Authorization: Bearer <JWT>
X-Service-Token: <credencial-de-servicio>
Content-Type: application/json

{ "configurationVersion": 1 }
```

La versión es un entero positivo. Respuesta de cierre confirmado (`200`):

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "status": "CLOSED"
}
```

Las respuestas de error usan `{ "code": "...", "message": "..." }`:

| HTTP | `code` | `message` | Condición |
|---|---|---|---|
| `400` | `INVALID_REQUEST` | `Solicitud inválida.` | JSON inválido o versión ausente, no entera o no positiva. |
| `401` | `UNAUTHORIZED` | `Credenciales inválidas o ausentes.` | Falta o es inválido el JWT o la credencial de servicio; no identifica cuál falló. |
| `403` | `FORBIDDEN` | `Permisos insuficientes.` | JWT válido sin rol permitido. |
| `404` | `EVENT_NOT_FOUND` | `Evento no encontrado.` | El evento no existe en Entradas/Ventas. |
| `409` | `EXISTING_SALES` | `El evento tiene ventas registradas.` | El evento tiene ventas. |
| `409` | `CONFIGURATION_VERSION_MISMATCH` | `La versión solicitada no es la versión operativa.` | La versión no es la operativa, sea anterior, posterior o inexistente. |
| `500` | `INTERNAL_ERROR` | `Error interno.` | Error interno. |
| `503` | `SERVICE_UNAVAILABLE` | `Servicio no disponible.` | El servicio no puede atender por indisponibilidad. |

Las respuestas `400`, `404` y `409` indican que esa solicitud no cerró las ventas. En una repetición explícita para la misma versión operativa ya cerrada, Entradas/Ventas devuelve `200 CLOSED` sin reabrir ventas. Una versión que dejó de ser operativa recibe `409 CONFIGURATION_VERSION_MISMATCH`.

Entradas/Ventas coordina compra y cierre: si se confirma una compra primero, se rechaza el cierre; si se confirma el cierre primero, se rechaza la compra. Se considera que una operación se confirma primero cuando su transacción en la base de datos queda confirmada. El orden de llegada o de inicio de las solicitudes no determina el resultado. Tras confirmar el cierre, no se aceptan compras posteriores para esa versión. Solo con `200 CLOSED` Eventos oculta el evento y lo devuelve a `BORRADOR`; sin esa confirmación conserva `PUBLICADO`.

Eventos solo informa que la despublicación fue exitosa después de persistir su transición local a `BORRADOR`. Si Entradas/Ventas confirmó el cierre con `200 CLOSED`, pero Eventos no puede persistir esa transición, responde al solicitante con `500 INTERNAL_ERROR` y permite recuperarla mediante una nueva solicitud explícita de despublicación. Al repetir el cierre para la misma versión operativa, Entradas/Ventas responde `200 CLOSED` sin reabrir las ventas, para que Eventos vuelva a intentar persistir su transición. No se realizan reintentos automáticos ni se incorporan mecanismos adicionales de coordinación; la inconsistencia entre ambos servicios puede persistir hasta una nueva solicitud explícita.

Eventos usa un timeout configurable, inicialmente de cinco segundos. Un timeout o una respuesta técnica `500`/`503` no confirman que el cierre haya fallado. Eventos responde al solicitante con `503`:

```json
{
  "code": "SALES_CLOSE_UNCONFIRMED",
  "message": "No se pudo confirmar el cierre de ventas.",
  "correlationId": "req-001"
}
```

No se reintenta automáticamente. Una solicitud explícita posterior puede confirmar el cierre con `200 CLOSED`, conforme a la regla de repetición.

### Rechazos en la API pública de despublicación

Eventos usa códigos públicos propios, independientes de los códigos internos. Los nombres describen el recurso o la condición de negocio sin revelar detalles de Entradas/Ventas. `correlationId` identifica la solicitud pública.

| Respuesta interna | HTTP público | Código público |
|---|---|---|
| `404 EVENT_NOT_FOUND` | `404` | `EVENT_SALES_NOT_FOUND` |
| `409 EXISTING_SALES` | `409` | `EVENT_HAS_SALES` |
| `409 CONFIGURATION_VERSION_MISMATCH` | `409` | `EVENT_CONFIGURATION_CONFLICT` |

**HTTP 404**

```json
{
  "code": "EVENT_SALES_NOT_FOUND",
  "message": "No se encontró información de ventas para el evento.",
  "correlationId": "req-001"
}
```

**HTTP 409: ventas existentes**

```json
{
  "code": "EVENT_HAS_SALES",
  "message": "No se puede despublicar el evento porque tiene ventas.",
  "correlationId": "req-001"
}
```

**HTTP 409: conflicto de configuración**

```json
{
  "code": "EVENT_CONFIGURATION_CONFLICT",
  "message": "No se puede despublicar el evento por un conflicto de configuración.",
  "correlationId": "req-001"
}
```

## 3. Eventos de bitácora

**Emisor:** cada servicio. **Receptor:** Bitácora. **Medio:** RabbitMQ.

### Topología RabbitMQ

#### Auditoría

| Elemento | Valor |
|---|---|
| Exchange | `ticketera.audit` |
| Tipo | `direct` |
| Durable | `true` |
| Routing key | `audit.event` |
| Cola | `audit.events` |
| Binding | `audit.events ← audit.event` |

Recibe los eventos `INICIADA` y `CIERRE` destinados a Bitácora.

#### ACK de Bitácora

**Exchange**

| Elemento | Valor |
|---|---|
| Exchange | `ticketera.audit.ack` |
| Tipo | `direct` |
| Durable | `true` |

**Routing keys, colas y bindings**

Todas las colas son durables.

| Servicio emisor | Routing key | Cola | Binding |
|---|---|---|---|
| Eventos | `events` | `events.audit.ack` | `events.audit.ack ← events` |
| Entradas/Ventas | `sales` | `sales.audit.ack` | `sales.audit.ack ← sales` |
| Identidad | `identity` | `identity.audit.ack` | `identity.audit.ack ← identity` |
| Bitácora | `audit` | `audit.audit.ack` | `audit.audit.ack ← audit` |

Se utiliza el valor del campo `service` del ACK como routing key.

El ACK contiene `service`, `correlationId` y `eventType`. Bitácora lo publica después de persistir centralmente el evento.

Cada servicio genera un `correlationId` único por solicitud HTTP y registra dos eventos JSON: `INICIADA` antes de autenticación y lógica de negocio y `CIERRE` al completar la solicitud.

| Campo | Tipo | Evento y significado |
|---|---|---|
| `correlationId` | string | Ambos; ID único de la solicitud HTTP. |
| `eventType` | string | Ambos; `INICIADA` o `CIERRE`. |
| `service` | string | Ambos; servicio emisor. |
| `occurredAt` | string ISO 8601 | Ambos; momento del evento. |
| `method` | string | `INICIADA`; método HTTP. |
| `path` | string | `INICIADA`; ruta sin query string. |
| `parentCorrelationId` | string o `null` | `CIERRE`; ID validado de la solicitud interna que originó esta llamada, o `null`. |
| `userId` | string, opcional | `CIERRE`; usuario autenticado, si existe. |
| `roles` | array de string, opcional | `CIERRE`; roles del usuario autenticado, si existen. |
| `authenticationResult` | string | `CIERRE`; `AUTHENTICATED`, `UNAUTHENTICATED` o `NOT_REQUIRED`. |
| `httpStatus` | integer | `CIERRE`; código HTTP de la respuesta. |
| `durationMs` | integer no negativo | `CIERRE`; duración desde la recepción hasta completar la respuesta. |

Inicio:

```json
{
  "correlationId": "req-001",
  "eventType": "INICIADA",
  "service": "events",
  "occurredAt": "2026-12-15T18:00:00Z",
  "method": "POST",
  "path": "/api/v1/events"
}
```

Cierre:

```json
{
  "correlationId": "req-001",
  "parentCorrelationId": null,
  "eventType": "CIERRE",
  "service": "events",
  "occurredAt": "2026-12-15T18:00:01Z",
  "userId": "user-001",
  "roles": ["EVENT_OWNER"],
  "authenticationResult": "AUTHENTICATED",
  "httpStatus": 201,
  "durationMs": 1000
}
```

`AUTHENTICATED` indica que las credenciales se validaron correctamente, incluso si la autorización posterior falla con `403`. `UNAUTHENTICATED` indica que faltan credenciales o son inválidas en una ruta que requiere autenticación. `NOT_REQUIRED` indica que la ruta no requiere autenticación.

Los dos eventos de una misma solicitud HTTP usan el mismo `correlationId`. Una llamada HTTP interna es otra solicitud y el receptor genera su propio `correlationId`. El emisor envía el ID de su solicitud en `X-Parent-Correlation-Id`; el receptor registra ese valor como `parentCorrelationId` en `CIERRE` solo para una ruta interna y después de validar la credencial de servicio. Un JWT de usuario por sí solo no acredita el origen interno. En rutas públicas se ignora `X-Parent-Correlation-Id`; en rutas internas, una credencial de servicio ausente o inválida se rechaza y el valor recibido no se registra como padre. Si no hay un padre validado, `parentCorrelationId` es `null`. El inicio no incluye este campo. La credencial de servicio no se registra.

Cada servicio persiste `INICIADA` junto con su evento en la outbox local antes de continuar con la solicitud. Si falla esa persistencia inicial, publica el inicio directamente a RabbitMQ y espera publisher confirm; el procesamiento puede continuar si se confirma. Si también falla el fallback, responde `503` sin ejecutar autenticación ni lógica de negocio.

Al completar la solicitud, cada servicio persiste `CIERRE` junto con su evento en la outbox local. Si falla la persistencia local del cierre, intenta publicarlo directamente a RabbitMQ con el mismo `correlationId` y `eventType: "CIERRE"`, independientemente de cómo se registró el inicio. Si también falla ese fallback, informa el error operativo y conserva la respuesta funcional. Si el cierre no llega a Bitácora, el inicio permanece identificable como incompleto.

La replicación hacia Bitácora es asíncrona y reintentable. Los registros de la outbox local permanecen pendientes hasta recibir un ACK de aplicación de Bitácora; el emisor solo entonces marca como centralizado el evento identificado por `correlationId` y `eventType`. Después de persistir el evento centralmente, Bitácora confirma el consumo a RabbitMQ y publica el ACK en una cola durable de confirmaciones del servicio emisor. El ACK contiene `service`, `correlationId` y `eventType`; `service` identifica al emisor y enruta la confirmación a su cola. Por ejemplo:

```json
{
  "service": "events",
  "correlationId": "req-001",
  "eventType": "INICIADA"
}
```

Bitácora deduplica por `correlationId` y `eventType` y asocia inicio y cierre aunque lleguen fuera de orden. Si recibe de nuevo un evento ya persistido, vuelve a publicar el mismo ACK sin crear otro evento lógico. Si el ACK se pierde, el emisor conserva el evento pendiente y lo reintenta; el duplicado persistido provoca un nuevo ACK. Publisher confirm acredita la publicación en RabbitMQ, no la persistencia en Bitácora ni permite por sí solo retirar el evento de la outbox. Los fallos de auditoría posteriores al inicio no alteran el resultado de negocio.

Un `INICIADA` sin `CIERRE` se identifica como incompleto al superar un umbral configurado holgadamente mayor que el timeout HTTP máximo, con margen para el procesamiento legítimo. La ausencia del cierre no implica que la operación de negocio haya fallado.

### Consulta administrativa

`GET /api/v1/admin/audit-logs` permite al Administrador consultar la bitácora de solo lectura. Requiere `Authorization` con esquema Bearer y un JWT cuyo rol incluya `ADMINISTRADOR`.

Parámetros opcionales de filtro:

| Parámetro | Significado |
|---|---|
| `from` | Límite inferior inclusivo de `occurredAt`, en ISO 8601 con desplazamiento UTC explícito. |
| `to` | Límite superior inclusivo de `occurredAt`, en ISO 8601 con desplazamiento UTC explícito. |
| `service` | Servicio emisor. |
| `httpStatus` | Código HTTP del evento `CIERRE`. |
| `userId` | Usuario asociado al evento `CIERRE`. |
| `correlationId` | ID de correlación de la solicitud HTTP. |

`page` y `size` son parámetros obligatorios enteros positivos. La numeración de página comienza en `1`. Los resultados se ordenan cronológicamente en orden descendente, del registro más reciente al más antiguo.

Ejemplo de consulta:

```http
GET /api/v1/admin/audit-logs?from=2026-12-01T00:00:00Z&to=2026-12-31T23:59:59Z&service=events&httpStatus=201&userId=user-001&correlationId=req-001&page=1&size=20
Authorization: Bearer <JWT>
```

La respuesta `200` incluye `content` como un array de eventos independientes; no combina `INICIADA` y `CIERRE`. Cada elemento siempre incluye `correlationId`, `eventType`, `service` y `occurredAt`.

Los elementos `INICIADA` incluyen `method` y `path`. Los elementos `CIERRE` incluyen `parentCorrelationId`, `authenticationResult`, `httpStatus` y `durationMs`; `userId` y `roles` se incluyen cuando existen. Si no hay un padre validado, `parentCorrelationId` es `null`. El `path` no incluye query string.

Los metadatos describen la página solicitada y el conjunto completo de resultados coincidentes, antes de paginar: `page` es el número de página solicitado, comenzando en `1`; `size` es la cantidad máxima de elementos en `content`; `totalElements` es la cantidad total de eventos coincidentes; `totalPages` es la cantidad de páginas necesarias para esos eventos y vale `0` cuando no hay coincidencias.

Ejemplo:

```json
{
  "content": [
    {
      "correlationId": "req-001",
      "eventType": "CIERRE",
      "service": "events",
      "occurredAt": "2026-12-15T18:00:01Z",
      "parentCorrelationId": null,
      "userId": "user-001",
      "roles": ["EVENT_OWNER"],
      "authenticationResult": "AUTHENTICATED",
      "httpStatus": 201,
      "durationMs": 1000
    },
    {
      "correlationId": "req-001",
      "eventType": "INICIADA",
      "service": "events",
      "occurredAt": "2026-12-15T18:00:00Z",
      "method": "POST",
      "path": "/api/v1/events"
    }
  ],
  "page": 1,
  "size": 20,
  "totalElements": 2,
  "totalPages": 1
}
```

Los errores usan `code`, `message` y `correlationId` de la solicitud actual:

| HTTP | Código | Condición |
|---|---|---|
| `400` | `INVALID_REQUEST` | Filtros o parámetros inválidos. |
| `401` | `UNAUTHORIZED` | JWT ausente o inválido. |
| `403` | `FORBIDDEN` | Usuario autenticado sin rol `ADMINISTRADOR`. |

Los registros excluyen cuerpos de solicitudes y respuestas, contraseñas y tokens. Se conservan durante el proyecto académico, sin borrado manual ni purga automática en Etapa I.

## 4. Disponibilidad, compra y tickets

**Cliente → Entradas/Ventas. Medio:** HTTP.

- **Disponibilidad pública:** devuelve versión, precios, asientos y cupos disponibles para un evento futuro cuyo inventario se inicializó con éxito. Puede consultarse inmediatamente después de esa inicialización local, sin depender de que Eventos reciba o procese el `SUCCESS` ni marque el evento `PUBLICADO`; esto no implica que el evento sea descubrible en el catálogo público. Antes de procesar el comando `event.published` de activación de ventas, esta disponibilidad solo puede consultarse mientras el evento siga siendo futuro (`now < startsAt`). Si existe una versión de inventario operativa y `now >= startsAt`, incluido el instante exacto de inicio, responde `409 EVENT_ALREADY_STARTED`, aunque todavía no se haya procesado `event.published`. Es informativa; una compra vuelve a validar la disponibilidad, que las ventas estén abiertas y el precio autoritativo.
- **Interfaz HTTP de disponibilidad:** `GET /api/v1/events/{eventId}/availability` es pública, no requiere JWT y no recibe parámetros de consulta. Responde `200` con `eventId`, `configurationVersion`, `seats` y `zones`. Cada asiento disponible informa `zoneId`, `seatNumber` y `price`; cada zona informa `zoneId`, `availableQuantity` y `price`. Un asiento se identifica por la combinación `zoneId` y `seatNumber`; no se usa un `seatId` opaco. Las listas están vacías cuando no hay elementos disponibles de esa modalidad.

Ejemplo de respuesta de disponibilidad (`200`):

```json
{
  "eventId": "evt-001",
  "configurationVersion": 2,
  "seats": [
    {
      "zoneId": "PLATEA",
      "seatNumber": 15,
      "price": "45000.00"
    }
  ],
  "zones": [
    {
      "zoneId": "CAMPO",
      "availableQuantity": 120,
      "price": "35000.00"
    }
  ]
}
```

Si falla la inicialización antes de que exista una versión operativa, no se expone inventario parcial. Si falla la sustitución de una versión operativa, se conserva la versión anterior completa y se aplican las reglas existentes de disponibilidad; la configuración fallida no se expone parcialmente.

### Verificación interna de existencia

**Emisor:** Entradas/Ventas. **Receptor:** Eventos. **Medio:** HTTP interno. Entradas/Ventas consulta a Eventos únicamente si no tiene una versión de inventario operativa, tanto para resolver una consulta de disponibilidad como para procesar una compra. Si tiene una versión operativa, aplica las reglas correspondientes con el inventario local, sin consultar este endpoint.

```http
GET /api/v1/internal/events/evt-001/existence
X-Service-Token: <credencial-de-servicio>
```

Eventos valida la credencial de servicio compartida existente, configurada por entorno, sin exigir un JWT del usuario final. El endpoint no es público y su acceso es restringido. La credencial compartida no identifica individualmente al servicio emisor; Entradas/Ventas es el consumidor previsto.

La consulta verifica exclusivamente si existe el evento, independientemente de su estado, incluidos `BORRADOR`, `PENDIENTE_PUBLICACION`, `ERROR_PUBLICACION`, `PUBLICADO` y `FINALIZADO`. No comprueba visibilidad pública, permisos del usuario, publicación ni inventario.

Si existe, Eventos responde `200 OK` con el identificador consultado:

```json
{
  "eventId": "evt-001",
  "exists": true
}
```

Si no existe, responde `404 EVENT_NOT_FOUND` con el formato común de errores:

```json
{
  "code": "EVENT_NOT_FOUND",
  "message": "Evento no encontrado.",
  "correlationId": "req-interna-001"
}
```

Para una consulta pública de disponibilidad, Entradas/Ventas interpreta un `200` válido con `exists: true` y el `eventId` consultado como `409 INVENTORY_NOT_INITIALIZED`. Para una compra, ese mismo `200` válido indica que el evento existe, pero no hay inventario operativo local; responde `409 SALE_NOT_OPEN`, porque las ventas todavía no están habilitadas. En ambos casos, solo un `404` válido correspondiente al error `EVENT_NOT_FOUND` de este endpoint produce `404 EVENT_NOT_FOUND`; cualquier otro `404` no confirma inexistencia. Ante timeout, error de conexión, rechazo de la credencial o respuesta inesperada o inválida, responde `503 SERVICE_UNAVAILABLE` sin afirmar si el evento existe. El timeout de la consulta es de 2 segundos y no se realizan reintentos automáticos. Ante timeout, error de conexión, rechazo de la credencial o respuesta inesperada o inválida, Entradas/Ventas responde `503 SERVICE_UNAVAILABLE` sin afirmar si el evento existe.

Errores de disponibilidad:

| HTTP | Código | Condición |
|---|---|---|
| `404` | `EVENT_NOT_FOUND` | El evento no existe. |
| `409` | `INVENTORY_NOT_INITIALIZED` | El evento existe, pero su inventario todavía no está inicializado. |
| `409` | `EVENT_ALREADY_STARTED` | Existe una versión de inventario operativa y `now >= startsAt`, incluido el instante de inicio. |
| `503` | `SERVICE_UNAVAILABLE` | No se pudo verificar la existencia del evento. |

Estas respuestas incluyen el `correlationId` de la solicitud original de disponibilidad. Para un evento inexistente:

```json
{
  "code": "EVENT_NOT_FOUND",
  "message": "Evento no encontrado.",
  "correlationId": "req-001"
}
```

Para un evento existente cuyo inventario todavía no está inicializado:

```json
{
  "code": "INVENTORY_NOT_INITIALIZED",
  "message": "El inventario del evento todavía no está inicializado.",
  "correlationId": "req-002"
}
```

Para un evento con inventario operativo cuya hora de inicio ya llegó:

```json
{
  "code": "EVENT_ALREADY_STARTED",
  "message": "El evento ya comenzó.",
  "correlationId": "req-004"
}
```

Cuando no se puede verificar la existencia:

```json
{
  "code": "SERVICE_UNAVAILABLE",
  "message": "No se pudo verificar la existencia del evento.",
  "correlationId": "req-003"
}
```

La respuesta no expone credenciales ni detalles internos.

- **Compra:** `POST /api/v1/purchases` requiere un JWT válido con rol `CLIENTE` y la cabecera no vacía `Idempotency-Key`. Recibe JSON:

  ```http
  POST /api/v1/purchases
  Authorization: Bearer <JWT>
  Idempotency-Key: purchase-001
  Content-Type: application/json
  ```

  ```json
  {
    "eventId": "evt-001",
    "configurationVersion": 2,
    "seats": [
      { "zoneId": "PLATEA", "seatNumber": 15 }
    ],
    "zones": [
      { "zoneId": "CAMPO", "quantity": 2 }
    ]
  }
  ```

`eventId` debe ser una cadena no vacía; `configurationVersion`, un entero positivo; `seats` y `zones`, arrays obligatorios que pueden estar vacíos, pero no ambos a la vez. Cada asiento requiere un `zoneId` no vacío y un `seatNumber` entero positivo. Cada zona requiere un `zoneId` no vacío y una `quantity` entera positiva. No se permiten ítems duplicados. Los campos ausentes, los tipos o valores inválidos, una selección vacía o la falta de `Idempotency-Key` reciben `400 INVALID_REQUEST`; no inician una operación ni consumen la clave. El Cliente no envía `userId` ni precios: la identidad se obtiene del JWT y los precios se leen del inventario vigente.

La compra exitosa responde `201 Created` con el total calculado y los tickets emitidos:

  ```json
  {
    "purchaseId": "pur-001",
    "purchasedAt": "2026-12-15T18:00:00Z",
    "totalPaid": "105000.00",
    "tickets": [
      {
        "ticketId": "tkt-001",
        "eventName": "Festival de Verano",
        "eventDateTime": "2027-01-20T21:00:00-03:00",
        "location": "Estadio Central",
        "zoneId": "PLATEA",
        "seatNumber": 15,
        "pricePaid": "45000.00"
      },
      {
        "ticketId": "tkt-002",
        "eventName": "Festival de Verano",
        "eventDateTime": "2027-01-20T21:00:00-03:00",
        "location": "Estadio Central",
        "zoneId": "CAMPO",
        "pricePaid": "30000.00"
      },
      {
        "ticketId": "tkt-003",
        "eventName": "Festival de Verano",
        "eventDateTime": "2027-01-20T21:00:00-03:00",
        "location": "Estadio Central",
        "zoneId": "CAMPO",
        "pricePaid": "30000.00"
      }
    ]
  }
  ```

`seatNumber` aparece solo en tickets numerados. Los valores descriptivos y los precios de los tickets son instantáneas de la compra. Si algún ítem no está disponible, se rechaza la compra completa y se identifican los ítems en conflicto; no se crea una compra ni se modifica el inventario. Un pago rechazado tampoco crea una compra, modifica inventario ni emite tickets.
- Si las ventas todavía no se habilitaron o ya se cerraron cuando se procesa la compra, se responde `409 SALE_NOT_OPEN` sin alterar el inventario. Si la `configurationVersion` enviada no coincide con la vigente, se responde `409 CONFIGURATION_VERSION_MISMATCH` sin alterar el inventario. Si uno o más ítems no están disponibles, se responde `409 INVENTORY_UNAVAILABLE`; `details` contiene `seats: [{zoneId, seatNumber}]` y `zones: [{zoneId, requestedQuantity, availableQuantity}]`, limitados a los ítems en conflicto. Un rechazo determinista del pago responde `422 PAYMENT_REJECTED`. Los rechazos funcionales se conservan para idempotencia.

Los errores de `POST /api/v1/purchases` usan `code`, `message` y `correlationId` de la solicitud:

  | HTTP | Código | Mensaje | Condición |
  |---|---|---|---|
  | `400` | `INVALID_REQUEST` | `Solicitud inválida.` | Request inválido, selección vacía/duplicada o falta de `Idempotency-Key`. |
  | `401` | `UNAUTHORIZED` | `Credenciales inválidas o ausentes.` | JWT ausente o inválido. |
  | `403` | `FORBIDDEN` | `Permisos insuficientes.` | Usuario autenticado sin rol `CLIENTE`. |
  | `404` | `EVENT_NOT_FOUND` | `Evento no encontrado.` | El evento no existe. |
  | `409` | `SALE_NOT_OPEN` | `Las ventas del evento no están abiertas.` | Las ventas todavía no fueron habilitadas o ya se cerraron; también se responde cuando `/existence` confirma que el evento existe, pero no hay inventario operativo local. |
  | `503` | `SERVICE_UNAVAILABLE` | `No se pudo verificar la existencia del evento.` | No se pudo verificar la existencia mediante `/existence`. |
  | `409` | `CONFIGURATION_VERSION_MISMATCH` | `La versión de inventario no está vigente.` | La versión enviada no coincide con la operativa. |
  | `409` | `INVENTORY_UNAVAILABLE` | `Una parte de la selección no está disponible.` | Uno o más asientos o cantidades solicitados no están disponibles; incluye `details`. |
  | `409` | `IDEMPOTENCY_KEY_REUSED` | `La clave de idempotencia ya fue utilizada con otro contenido.` | La clave ya está asociada a otro contenido; no altera el resultado original. |
  | `422` | `PAYMENT_REJECTED` | `El pago fue rechazado.` | El simulador de pago rechaza la operación. |

- La compra es íntegra: si uno o más ítems solicitados no tienen disponibilidad suficiente, se rechaza la compra completa, se identifican los ítems en conflicto, no se crea una compra ni se modifica el inventario, aunque otros ítems del pedido estén disponibles. Un pago rechazado tampoco crea una compra, modifica el inventario ni emite tickets. El resultado del rechazo se conserva para la idempotencia: repetir la solicitud con la misma `Idempotency-Key` y contenido devuelve el mismo rechazo, sin volver a evaluar el pago ni ejecutar nuevamente la operación. Reutilizar la clave con contenido diferente se rechaza por conflicto.
- Si una compra se rechaza con `SALE_NOT_OPEN`, ese resultado queda asociado a la clave. Tras habilitarse las ventas, un nuevo intento usa una nueva `Idempotency-Key`.
- **Historial:** `GET /api/v1/purchases?page={page}&size={size}` requiere un JWT válido de un usuario con rol `CLIENTE`. `page` y `size` son enteros positivos obligatorios; `page` comienza en `1`. Responde `200` con las compras propias resumidas en `content`, ordenadas por fecha de compra descendente, y con los metadatos `page`, `size`, `totalElements` y `totalPages`. `size` es la cantidad máxima de compras en `content`; `totalElements` cuenta las compras propias antes de paginar; `totalPages` indica la cantidad de páginas necesarias y vale `0` si no hay compras.
- **Detalle:** `GET /api/v1/purchases/{purchaseId}` requiere el mismo acceso y responde `200` con la compra propia y sus tickets. El historial contiene solo resúmenes; los tickets se devuelven en el detalle. El nombre, fecha, ubicación, zona/asiento y precio de cada ticket proceden de las instantáneas históricas de la compra, no de la configuración actual del evento.
- El JWT identifica al Cliente; no se recibe `userId` en la ruta ni en los parámetros. Una compra inexistente y una compra perteneciente a otra persona responden ambas `404` con la misma respuesta, sin revelar si la compra existe.

Respuesta del historial (`200`):

```json
{
  "content": [
    {
      "purchaseId": "pur-001",
      "purchasedAt": "2026-12-15T18:00:00Z",
      "eventName": "Festival de Verano",
      "eventDateTime": "2027-01-20T21:00:00-03:00",
      "totalPaid": "45000.00"
    }
  ],
  "page": 1,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

Respuesta del detalle (`200`):

```json
{
  "purchaseId": "pur-001",
  "purchasedAt": "2026-12-15T18:00:00Z",
  "totalPaid": "45000.00",
  "tickets": [
    {
      "ticketId": "tkt-001",
      "eventName": "Festival de Verano",
      "eventDateTime": "2027-01-20T21:00:00-03:00",
      "location": "Estadio Central",
      "zoneId": "PLATEA",
      "seatNumber": 15,
      "pricePaid": "45000.00"
    }
  ]
}
```

`seatNumber` aparece solo para tickets de asiento numerado. Los importes se representan como cadenas decimales en ARS con dos posiciones.

Los errores usan `code`, `message` y `correlationId` de la solicitud actual:

| HTTP | Código | Condición |
|---|---|---|
| `400` | `INVALID_REQUEST` | Parámetros de paginación ausentes o inválidos. |
| `401` | `UNAUTHORIZED` | JWT ausente o inválido. |
| `403` | `FORBIDDEN` | Usuario autenticado sin rol `CLIENTE`. |
| `404` | `PURCHASE_NOT_FOUND` | La compra no existe o no pertenece al Cliente autenticado; ambas condiciones tienen la misma respuesta. |

Para ambas condiciones, el detalle responde:

```json
{
  "code": "PURCHASE_NOT_FOUND",
  "message": "Compra no encontrada.",
  "correlationId": "req-001"
}
```

`Idempotency-Key` identifica la operación de compra dentro del ámbito del Cliente; dos Clientes pueden usar el mismo valor para operaciones independientes, sin conflictos ni acceso cruzado a resultados. Entradas/Ventas conserva sin expiración automática la asociación entre Cliente, `Idempotency-Key`, contenido y resultado, sea exitoso o rechazado.

Al repetir una solicitud con la misma clave y contenido, Entradas/Ventas devuelve el resultado original sin crear otra compra, descontar nuevamente inventario, emitir tickets duplicados ni volver a evaluar el pago. Si la solicitud original sigue en procesamiento, incluida la llegada simultánea de repeticiones, solo una solicitud inicia la compra; las demás esperan su finalización y reciben el resultado guardado. Si se alcanza el límite de espera para una repetición antes de que venza el timeout HTTP de la solicitud, responde `202 Accepted` con el código `IDEMPOTENCY_REQUEST_IN_PROGRESS`, el mensaje `La solicitud con esta clave aún está en procesamiento.` y el `correlationId` de la solicitud actual. Incluye la cabecera `Retry-After` con el tiempo recomendado para volver a intentar; el servidor determina el valor de cada respuesta y el contrato no fija un intervalo. La operación original continúa y no se inicia una segunda operación. Al reintentar se envían la misma clave y el mismo contenido; cuando la operación original termina, se devuelve el resultado guardado.

Si se repite la clave con contenido diferente, la solicitud se rechaza con HTTP `409 Conflict` y código `IDEMPOTENCY_KEY_REUSED`, con el mensaje `La clave de idempotencia ya fue utilizada con otro contenido.`. No se crea otra compra, no se modifica el inventario ni se vuelve a evaluar el pago; el resultado original permanece intacto. `correlationId` identifica cada solicitud HTTP; al devolver un resultado de error en una repetición, se usa el `correlationId` de esa nueva solicitud. Las repeticiones con el mismo contenido conservan el estado HTTP y el cuerpo del resultado original, sustituyendo el `correlationId` por el de la solicitud actual.

Ejemplo de respuesta cuando la repetición sigue en procesamiento:

```http
HTTP/1.1 202 Accepted
Retry-After: <segundos hasta el próximo intento recomendado>
Content-Type: application/json
```

```json
{
  "code": "IDEMPOTENCY_REQUEST_IN_PROGRESS",
  "message": "La solicitud con esta clave aún está en procesamiento.",
  "correlationId": "req-003"
}
```

Ejemplo: una compra y su reintento usan la misma `Idempotency-Key` y contenido, pero corresponden a solicitudes HTTP distintas.

Primera respuesta (`409`):

```json
{
  "code": "INVENTORY_UNAVAILABLE",
  "message": "Una parte de la selección no está disponible.",
  "correlationId": "req-001",
  "details": {
    "seats": [{ "zoneId": "PLATEA", "seatNumber": 15 }],
    "zones": []
  }
}
```

Respuesta al reintento (`409`):

```json
{
  "code": "INVENTORY_UNAVAILABLE",
  "message": "Una parte de la selección no está disponible.",
  "correlationId": "req-002",
  "details": {
    "seats": [{ "zoneId": "PLATEA", "seatNumber": 15 }],
    "zones": []
  }
}
```

## 5. Identidad y acceso

**Cliente o Administrador → Identidad. Medio:** HTTP. Los servicios protegidos validan el JWT localmente; no consultan a Identidad por cada solicitud.

| Operación | Acceso y comportamiento definido |
|---|---|
| Registro | Público. Recibe correo y contraseña; crea una cuenta con correo normalizado único y solo el rol `CLIENTE`. Devuelve la identidad sin credenciales sensibles. |
| Login | Público. Valida las credenciales y emite un JWT con los roles vigentes y vencimiento de 30 minutos. Las credenciales inválidas no producen un token. |
| Búsqueda de cliente | Exclusiva de Administrador; necesaria para gestionar el rol `EVENT_OWNER`. |
| Asignación y revocación de `EVENT_OWNER` | Exclusivas de Administrador e idempotentes. El rol `CLIENTE` se conserva y no se permite asignar `ADMINISTRADOR` mediante la gestión habitual. |

El JWT usa RS256 y los claims `sub` (ID del usuario), `roles` y `exp` (vencimiento). Identidad conserva exclusivamente la clave privada. Los servicios que validan JWT reciben únicamente la clave pública mediante la variable de entorno `JWT_PUBLIC_KEY`, la cargan al iniciar y validan localmente firma, vencimiento y claims. No se agrega un endpoint para distribuir la clave pública. Un cambio de roles no modifica los tokens emitidos: sus claims permanecen vigentes hasta su vencimiento. `roles` se representa como un array de cadenas con valores únicos; su orden no tiene significado y se compara como conjunto. Por ejemplo, `["CLIENTE", "EVENT_OWNER"]` y `["EVENT_OWNER", "CLIENTE"]` representan los mismos roles. Para las solicitudes protegidas, el cliente envía el JWT en la cabecera HTTP `Authorization`, usando el esquema `Bearer` seguido del token.

Ejemplo de payload JWT:

```json
{
  "sub": "usr-001",
  "roles": ["CLIENTE", "EVENT_OWNER"],
  "exp": 1795200000
}
```

El Administrador inicial se aprovisiona desde el entorno, sin endpoint. El proceso es idempotente, no sobrescribe cuentas existentes y falla claramente si falta la configuración requerida y aún no existe un Administrador.

### Credencial compartida entre servicios

Los servicios Eventos y Entradas/Ventas utilizan una credencial compartida `SERVICE_TOKEN`, configurada independientemente en ambos servicios. Las llamadas HTTP internas que requieren esta credencial la envían mediante `X-Service-Token`. La clave privada, la clave pública y la credencial se configuran fuera del repositorio y no se incluyen en registros. La forma concreta de inyectar estas variables en contenedores y entornos se resuelve durante la implementación.

### Validación de registro y login

- En ambas operaciones, el correo se normaliza quitando espacios al principio y al final y convirtiéndolo a minúsculas antes de buscarlo o guardarlo. Debe tener una única `@`, partes local y de dominio no vacías, ningún espacio interno y como máximo 254 caracteres. La unicidad se aplica al correo normalizado. No se verifica la existencia del dominio ni se envía un correo de confirmación.
- En registro, la contraseña tiene al menos 8 caracteres, sin exigir mayúsculas, números ni símbolos. En ambas operaciones admite como máximo 72 bytes en UTF-8 y se usa exactamente como se ingresó, sin recortarla ni normalizarla. Login no aplica el mínimo de 8 caracteres, pero rechaza una contraseña vacía.

| Operación | Condición | Respuesta |
|---|---|---|
| Registro | Correo o contraseña no cumplen las reglas | `400 INVALID_REQUEST` |
| Registro | Correo normalizado ya registrado | `409 EMAIL_ALREADY_REGISTERED`, mensaje `Ya existe una cuenta registrada con ese correo electrónico.` |
| Login | Datos ausentes, correo que incumple las reglas o contraseña vacía o de más de 72 bytes UTF-8 | `400 INVALID_REQUEST` |
| Login | Correo no registrado o contraseña incorrecta | `401 INVALID_CREDENTIALS`, mensaje `Correo electrónico o contraseña inválidos.` para ambos casos |

### Registro

`POST /api/v1/auth/register` es público y recibe:

```http
Content-Type: application/json
```

```json
{
  "email": "persona@example.test",
  "password": "contraseña"
}
```

Si el registro es exitoso, responde `201 Created`:

```json
{
  "userId": "usr-001",
  "email": "persona@example.test",
  "roles": ["CLIENTE"]
}
```

La respuesta no incluye credenciales sensibles. Si los datos no cumplen las reglas, responde `400 INVALID_REQUEST`; si el correo normalizado ya existe, responde `409 EMAIL_ALREADY_REGISTERED` con el mensaje `Ya existe una cuenta registrada con ese correo electrónico.`.

### Login

`POST /api/v1/auth/login` es público y recibe:

```http
Content-Type: application/json
```

```json
{
  "email": "persona@example.test",
  "password": "contraseña"
}
```

Si las credenciales son válidas, responde `200 OK`:

```json
{
  "accessToken": "<JWT>",
  "tokenType": "Bearer",
  "expiresIn": 1800
}
```

`expiresIn` se expresa en segundos. Si los datos no cumplen las reglas, responde `400 INVALID_REQUEST`; si el correo no está registrado o la contraseña es incorrecta, responde `401 INVALID_CREDENTIALS` con el mensaje `Correo electrónico o contraseña inválidos.` para ambos casos.

Los errores de registro y login usan `code`, `message` y `correlationId` de la solicitud actual.

### Búsqueda de cliente

`GET /api/v1/users?email=cliente%40example.test` requiere `Authorization: Bearer <JWT>` con rol `ADMINISTRADOR`. Identidad normaliza el correo con las reglas anteriores y busca una coincidencia exacta entre cuentas con rol `CLIENTE`. No incluye búsqueda parcial ni listado de usuarios.

Respuesta `200`:

```json
{
  "userId": "usr-001",
  "email": "cliente@example.test",
  "roles": ["CLIENTE", "EVENT_OWNER"]
}
```

Si no existe un Cliente con el correo normalizado, responde `404 USER_NOT_FOUND` sin revelar información de otras cuentas y aplicando el mismo control de autorización:

```json
{
  "code": "USER_NOT_FOUND",
  "message": "Cliente no encontrado.",
  "correlationId": "req-001"
}
```

Un correo ausente o inválido recibe `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.`; JWT ausente o inválido recibe `401 UNAUTHORIZED` con `Credenciales inválidas o ausentes.`, y la falta del rol Administrador recibe `403 FORBIDDEN` con `Permisos insuficientes.`. No se devuelve contraseña ni hash, y la query con el correo no se registra en Bitácora.

### Asignación y revocación de `EVENT_OWNER`

`PUT /api/v1/users/{userId}/roles/EVENT_OWNER` asigna el rol; `DELETE /api/v1/users/{userId}/roles/EVENT_OWNER` lo revoca. Ambas operaciones requieren `Authorization: Bearer <JWT>` con rol `ADMINISTRADOR` y no llevan cuerpo. Solo se aplican a usuarios con rol `CLIENTE`, que se conserva.

Ambas responden `200` con los roles resultantes, incluso al repetir una operación que ya se había aplicado. Ejemplo tras asignar:

```json
{
  "userId": "usr-001",
  "roles": ["CLIENTE", "EVENT_OWNER"]
}
```

Ejemplo tras revocar:

```json
{
  "userId": "usr-001",
  "roles": ["CLIENTE"]
}
```

| HTTP | Código | Condición |
|---|---|---|
| `400` | `INVALID_REQUEST` | Request o parámetro inválido; mensaje `Solicitud inválida.`. |
| `401` | `UNAUTHORIZED` | JWT ausente o inválido; mensaje `Credenciales inválidas o ausentes.`. |
| `403` | `FORBIDDEN` | Usuario autenticado sin rol `ADMINISTRADOR`; mensaje `Permisos insuficientes.`. |
| `404` | `USER_NOT_FOUND` | El usuario destinatario no existe o no es Cliente; no se revelan otras cuentas. |

Todos estos errores usan el formato `{ "code": "...", "message": "...", "correlationId": "..." }` y el `correlationId` de la solicitud actual. Los errores `400`, `401` y `403` usan respectivamente los códigos y mensajes indicados en la tabla. El error `404` usa `Cliente no encontrado.` para no revelar otras cuentas. No existe una ruta genérica de roles: un `PUT` o `DELETE` a `/api/v1/users/{userId}/roles/ADMINISTRADOR` responde `404 NOT_FOUND`, sin modificar cuentas ni roles.

Los cambios se reflejan en los JWT emitidos en el siguiente login; los tokens ya emitidos conservan sus claims hasta vencer.

## 6. API REST de gestión de eventos

Las rutas acordadas para la gestión y consulta de eventos son:

| Operación | Método y ruta |
|---|---|
| Crear borrador | `POST /api/v1/events` |
| Listar eventos | `GET /api/v1/events?page=1&size=20` |
| Consultar detalle | `GET /api/v1/events/{eventId}` |
| Editar evento y oferta | `PUT /api/v1/events/{eventId}` |
| Editar descripción después de una venta | `PATCH /api/v1/events/{eventId}/description` |
| Iniciar publicación | `POST /api/v1/events/{eventId}/publications` |
| Reintentar publicación fallida | `POST /api/v1/events/{eventId}/publication-retries` |
| Consultar estado de publicación | `GET /api/v1/events/{eventId}/publication-status` |
| Despublicar y volver a borrador | `POST /api/v1/events/{eventId}/unpublication` |

Las operaciones protegidas reciben el JWT en `Authorization` con esquema `Bearer`. El propietario del borrador se obtiene del usuario autenticado; no se recibe `ownerId` en el request. Los permisos y la visibilidad de los eventos se rigen por la sección de gestión de eventos de la spec. `POST /api/v1/events` requiere el rol `EVENT_OWNER`; un Administrador no puede crear eventos.

Las respuestas de error de la API REST de Eventos usan el objeto `{ "code": "...", "message": "...", "correlationId": "..." }`. `400 INVALID_REQUEST` identifica requests o parámetros inválidos y usa el mensaje `Solicitud inválida.`; `401 UNAUTHORIZED` identifica la falta o invalidez de JWT en una operación protegida y usa `Credenciales inválidas o ausentes.`; y `403 FORBIDDEN` identifica un usuario autenticado sin el rol requerido y usa `Permisos insuficientes.`. Todos incluyen el `correlationId` de la solicitud. Un evento inexistente y uno que el solicitante no está autorizado a consultar o modificar responden con el mismo `404`, sin revelar la existencia del evento. El código y el mensaje son `EVENT_NOT_FOUND` y `Evento no encontrado.` Los códigos específicos de la despublicación están definidos en la sección 2.

### Crear borrador

`POST /api/v1/events` recibe los datos descriptivos del evento y su oferta:

| Campo | Contenido |
|---|---|
| `name` | Obligatorio; cadena no vacía con el nombre del evento. |
| `description` | Obligatorio; cadena no vacía con la descripción del evento. |
| `type` | Obligatorio; cadena no vacía con el tipo del evento, independiente de su categoría. |
| `categoryId` | Obligatorio; identificador de categoría principal del catálogo controlado: `MUSICA`, `DEPORTES`, `TEATRO`, `CONFERENCIAS` u `OTROS`. |
| `participants` | Obligatorio; array de nombres no vacíos asociados al evento. Puede estar vacío; Eventos reutiliza participantes según la normalización acordada. |
| `startsAt` | Obligatorio; cadena con fecha y hora local de inicio en ISO 8601 y desplazamiento UTC exacto `-03:00`. |
| `location` | Obligatorio; cadena no vacía con la ubicación del evento en Argentina. |
| `zones` | Obligatorio; array de zonas con asientos numerados o cupo general, precio y modalidad, conforme al formato de inicialización de la sección 1. `type` acepta `NUMBERED` o `UNNUMBERED`. Puede estar vacío para completar la oferta posteriormente. |

Si falta un campo obligatorio, no tiene el tipo indicado o una cadena obligatoria está vacía, `POST /api/v1/events` y `PUT /api/v1/events/{eventId}` responden `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud. La creación no crea el evento y la edición no lo modifica. `startsAt` debe poder interpretarse como fecha y hora ISO 8601 con desplazamiento UTC exacto `-03:00`; si falta el desplazamiento o es otro, recibe la misma respuesta. No se requiere que la fecha sea futura para guardar el borrador.

Ejemplo de request:

```json
{
  "name": "Concierto de prueba",
  "description": "Descripción del evento",
  "type": "CONCIERTO",
  "categoryId": "MUSICA",
  "participants": ["Artista de ejemplo"],
  "startsAt": "2026-12-15T21:00:00-03:00",
  "location": "Estadio de ejemplo, Córdoba",
  "zones": [
    {
      "zoneId": "PLATEA",
      "priceARS": "45000.00",
      "type": "NUMBERED",
      "seatNumbers": [15, 16]
    },
    {
      "zoneId": "CAMPO",
      "priceARS": "30000.00",
      "type": "UNNUMBERED",
      "capacity": 500
    }
  ]
}
```

La identidad del propietario se toma del JWT autenticado, no del cuerpo. La creación exitosa responde `201 Created`:

```json
{
  "eventId": "evt-001",
  "status": "BORRADOR"
}
```

Un usuario autenticado sin `EVENT_OWNER`, incluido un Administrador, recibe `403 FORBIDDEN` con el mensaje `Permisos insuficientes.` y el `correlationId` de la solicitud.

Si el body falta, es JSON inválido o no cumple las validaciones del request, `POST /api/v1/events` responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud; no crea el evento. Un `categoryId` que no identifica una categoría del catálogo controlado se trata como request inválido y recibe la misma respuesta. La forma de cada zona debe corresponder a su modalidad: `NUMBERED` incluye `seatNumbers` y no puede incluir `capacity`; `UNNUMBERED` incluye `capacity` y no puede incluir `seatNumbers`. Una combinación incorrecta recibe la misma respuesta sin crear el evento. Cada `priceARS` debe representar un valor decimal positivo. La aplicación normaliza el importe a dos posiciones decimales: completa con ceros cuando tiene menos de dos decimales y aplica redondeo `HALF_UP` cuando tiene más de dos. Por ejemplo, `350` se convierte en `350.00`, `1500.5` en `1500.50` y `1500.755` en `1500.76`. El importe normalizado debe seguir siendo positivo. `capacity` debe ser un entero positivo. Un valor ausente, con tipo o formato incorrecto, o no positivo recibe la misma respuesta. Para `NUMBERED`, `seatNumbers` debe ser un array no vacío de enteros positivos, sin duplicados dentro de la zona; si no, recibe la misma respuesta. `zones[].type` debe ser `NUMBERED` o `UNNUMBERED`; si falta o tiene otro valor, recibe la misma respuesta. Cada `zoneId` debe ser una cadena no vacía, y cada elemento de `participants` debe ser un nombre representado por una cadena no vacía; valores ausentes, vacíos o de tipo incorrecto reciben la misma respuesta.

### Editar evento y oferta

`PUT /api/v1/events/{eventId}` recibe el mismo cuerpo completo que la creación de borrador. Los valores enviados reemplazan los datos editables y la oferta guardada del evento. Solo se puede editar un evento en `BORRADOR`; no se recibe `ownerId` en el request.

La respuesta exitosa es `200 OK`:

```json
{
  "eventId": "evt-001",
  "status": "BORRADOR"
}
```

Si el body falta, es JSON inválido o no cumple las validaciones del request, `PUT /api/v1/events/{eventId}` responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud; no modifica el evento. Un `categoryId` que no identifica una categoría del catálogo controlado se trata como request inválido y recibe la misma respuesta. La forma de cada zona debe corresponder a su modalidad: `NUMBERED` incluye `seatNumbers` y no puede incluir `capacity`; `UNNUMBERED` incluye `capacity` y no puede incluir `seatNumbers`. Una combinación incorrecta recibe la misma respuesta sin modificar el evento. Cada `priceARS` debe representar un valor decimal positivo. La aplicación normaliza el importe a dos posiciones decimales: completa con ceros cuando tiene menos de dos decimales y aplica redondeo `HALF_UP` cuando tiene más de dos. Por ejemplo, `350` se convierte en `350.00`, `1500.5` en `1500.50` y `1500.755` en `1500.76`. El importe normalizado debe seguir siendo positivo. `capacity` debe ser un entero positivo. Un valor ausente, con tipo o formato incorrecto, o no positivo recibe la misma respuesta. Para `NUMBERED`, `seatNumbers` debe ser un array no vacío de enteros positivos, sin duplicados dentro de la zona; si no, recibe la misma respuesta. `zones[].type` debe ser `NUMBERED` o `UNNUMBERED`; si falta o tiene otro valor, recibe la misma respuesta. Cada `zoneId` debe ser una cadena no vacía, y cada elemento de `participants` debe ser un nombre representado por una cadena no vacía; valores ausentes, vacíos o de tipo incorrecto reciben la misma respuesta.

Si el evento no está en `BORRADOR`, responde `409 Conflict` sin modificarlo:

```json
{
  "code": "EVENT_STATE_CONFLICT",
  "message": "No se puede editar la oferta del evento en su estado actual.",
  "correlationId": "req-001"
}
```

### Editar descripción después de una venta

`PATCH /api/v1/events/{eventId}/description` permite al propietario o a un Administrador cambiar únicamente la descripción, incluso después de la primera venta. Recibe:

```json
{
  "description": "Descripción actualizada"
}
```

La operación no modifica la oferta ni el estado de publicación. Responde `200 OK` con el identificador y el estado actual del evento:

```json
{
  "eventId": "evt-001",
  "status": "PUBLICADO"
}
```

Si falta `description` o su formato no es válido, responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud, sin modificar el evento.

### Iniciar publicación

`POST /api/v1/events/{eventId}/publications` no recibe cuerpo. Al iniciar la publicación de un borrador, Eventos incrementa la versión de configuración, registra el comando de inicialización y responde `202 Accepted`:

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "status": "PENDIENTE_PUBLICACION"
}
```

Si la misma versión ya tiene una publicación pendiente, la operación responde `202 Accepted` con el resultado pendiente existente, sin incrementar la versión ni crear otro comando. Si la versión ya está publicada, responde `200 OK` con el resultado publicado existente, sin iniciar otra publicación. Si el evento está en otro estado distinto de `BORRADOR`, `PENDIENTE_PUBLICACION` o `PUBLICADO`, responde `409 Conflict`:

```json
{
  "code": "EVENT_STATE_CONFLICT",
  "message": "No se puede publicar el evento en su estado actual.",
  "correlationId": "req-001"
}
```

### Reintentar publicación fallida

`POST /api/v1/events/{eventId}/publication-retries` no recibe cuerpo. El propietario o un Administrador puede solicitarlo cuando el evento está en `ERROR_PUBLICACION` por agotamiento de los reintentos automáticos de la etapa correspondiente, ya sea por errores transitorios o por falta de respuesta. Eventos conserva la misma versión de configuración y correlación, y crea un nuevo ciclo para la etapa que quedó sin confirmar:

- Si falló la inicialización, genera un `attemptId` nuevo, inicia con `retryNumber: 0` y vuelve a enviar el comando de inicialización.
- Si la inicialización ya terminó con `SUCCESS` y falló la activación, genera un `activationAttemptId` nuevo, inicia con `activationRetryNumber: 0` y vuelve a enviar `event.published`. No repite la inicialización del inventario.

Para un reintento de inicialización responde `202 Accepted`:

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "attemptId": "att-002",
  "status": "PENDIENTE_PUBLICACION"
}
```

Para un reintento de activación responde `202 Accepted`:

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "activationAttemptId": "act-002",
  "status": "PENDIENTE_PUBLICACION"
}
```

Si ya hay un reintento pendiente para esa versión y etapa, responde `202 Accepted` con el intento existente, sin crear otro comando. Un rechazo permanente (`REJECTED`) de cualquiera de las etapas no admite reintentar la misma versión: el propietario o un Administrador debe devolver el evento a `BORRADOR`, corregir la configuración y publicar una versión nueva. Si el evento no está en `ERROR_PUBLICACION` por agotamiento de reintentos automáticos o no admite reintento manual y no existe un reintento pendiente, responde `409 Conflict`:

```json
{
  "code": "EVENT_STATE_CONFLICT",
  "message": "No se puede reintentar la publicación del evento en su estado actual.",
  "correlationId": "req-001"
}
```

### Despublicar evento

`POST /api/v1/events/{eventId}/unpublication` no recibe cuerpo. Para un evento `PUBLICADO`, Eventos solicita el cierre de ventas de la versión operativa y solo después de recibir `200 CLOSED` y persistir localmente la transición responde `200 OK`:

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "status": "BORRADOR"
}
```

Si el evento ya está en `BORRADOR`, responde `200 OK` con ese estado sin volver a solicitar el cierre. Si existen ventas, responde `409 EVENT_HAS_SALES` y conserva el estado `PUBLICADO`. Si el cierre no se confirma o el resultado es incierto por timeout, responde `503 SALES_CLOSE_UNCONFIRMED` y conserva `PUBLICADO`. Si Entradas/Ventas confirma el cierre, pero Eventos no puede persistir su transición local, responde `500 INTERNAL_ERROR` y conserva `PUBLICADO`; una nueva solicitud explícita puede completar la transición repitiendo el cierre ya confirmado. Estos errores usan el formato y mensajes indicados en la sección 2. Si el evento está en `ERROR_PUBLICACION`, Eventos lo devuelve a `BORRADOR` sin solicitar un cierre a Entradas/Ventas y responde `200 OK` con `eventId`, la última `configurationVersion` y `status: "BORRADOR"`. El intento de publicación fallido queda obsoleto; cualquier resultado tardío de ese intento se ignora. Una publicación posterior inicia una versión nueva. Si el evento está en `PENDIENTE_PUBLICACION` o `FINALIZADO`, responde `409 EVENT_STATE_CONFLICT` con el mensaje `No se puede despublicar el evento en su estado actual.` y el `correlationId` de la solicitud, sin modificar el evento.

### Listar eventos

`GET /api/v1/events?page={page}&size={size}` permite consultar eventos según la visibilidad del solicitante. `page` y `size` son parámetros obligatorios, enteros positivos; la numeración de página comienza en `1`. Los resultados se ordenan por fecha y hora de inicio ascendente.

- Una persona anónima o un Cliente ve eventos `PUBLICADO` cuyo inicio todavía no llegó.
- Un Event Owner autenticado ve esos eventos y sus propios eventos en `BORRADOR` o `ERROR_PUBLICACION`, además de todos sus eventos cuyo inicio ya pasó, cualquiera sea su estado.
- Un Administrador autenticado puede ver todos los eventos y estados.

La respuesta `200` incluye en `content` resúmenes con `eventId`, `name`, `type`, `categoryId`, `startsAt`, `location`, `participants` y `status`. `totalElements` cuenta todos los eventos visibles coincidentes antes de paginar; `totalPages` es `0` cuando no hay resultados.

Si falta `page` o `size`, o alguno no es un entero positivo, responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.` y el `correlationId` de la solicitud; no devuelve resultados parciales.

```json
{
  "content": [
    {
      "eventId": "evt-001",
      "name": "Concierto de prueba",
      "type": "CONCIERTO",
      "categoryId": "MUSICA",
      "startsAt": "2026-12-15T21:00:00-03:00",
      "location": "Estadio de ejemplo, Córdoba",
      "participants": ["Artista de ejemplo"],
      "status": "PUBLICADO"
    }
  ],
  "page": 1,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

### Consultar detalle

`GET /api/v1/events/{eventId}` responde `200` con los datos descriptivos del evento:

```json
{
  "eventId": "evt-001",
  "name": "Concierto de prueba",
  "description": "Descripción del evento",
  "type": "CONCIERTO",
  "categoryId": "MUSICA",
  "participants": ["Artista de ejemplo"],
  "startsAt": "2026-12-15T21:00:00-03:00",
  "location": "Estadio de ejemplo, Córdoba",
  "status": "PUBLICADO"
}
```

Una persona anónima o un Cliente puede consultar eventos `PUBLICADO` cuyo inicio todavía no llegó. El propietario puede consultar sus propios eventos en cualquier estado, incluidos eventos pasados; un Administrador puede consultar cualquier evento. Para el propietario y el Administrador, la respuesta incluye además `configurationVersion` y `zones`. `configurationVersion` es la última versión enviada a publicación, o `null` si nunca se inició una publicación; es histórica y no necesariamente representa la oferta actual. `zones` contiene siempre la oferta actualmente guardada. Ninguno de esos campos representa la disponibilidad actual, que se consulta mediante `GET /api/v1/events/{eventId}/availability`.

Un Event Owner que no tiene también el rol Administrador puede consultar el detalle público de un evento ajeno `PUBLICADO` cuyo inicio todavía no llegó. En ese caso recibe exclusivamente los campos del detalle público, sin `configurationVersion`, `zones`, oferta guardada ni disponibilidad. La disponibilidad conserva las reglas de acceso de su endpoint específico; la consulta del detalle no concede permisos adicionales sobre otros endpoints protegidos. Si el usuario también tiene rol Administrador, conserva las facultades de consulta y modificación que corresponden a dicho rol.

Ejemplo adicional para propietario o Administrador:

```json
{
  "eventId": "evt-001",
  "name": "Concierto de prueba",
  "description": "Descripción del evento",
  "type": "CONCIERTO",
  "categoryId": "MUSICA",
  "participants": ["Artista de ejemplo"],
  "startsAt": "2026-12-15T21:00:00-03:00",
  "location": "Estadio de ejemplo, Córdoba",
  "status": "BORRADOR",
  "configurationVersion": null,
  "zones": [
    {
      "zoneId": "PLATEA",
      "priceARS": "45000.00",
      "type": "NUMBERED",
      "seatNumbers": [15, 16]
    },
    {
      "zoneId": "CAMPO",
      "priceARS": "30000.00",
      "type": "UNNUMBERED",
      "capacity": 500
    }
  ]
}
```

Un evento inexistente y un evento que el solicitante no está autorizado a ver producen el mismo `404` con código `EVENT_NOT_FOUND`, mensaje `Evento no encontrado.` y el `correlationId` de la solicitud, sin revelar la existencia de eventos ajenos.
