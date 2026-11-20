# Contratos v1 — Intercambios entre microservicios

Referencia de trabajo para Etapa I. Los formatos marcados **pendientes** no
están acordados y deben resolverse antes de integrar la interacción. Los
requisitos funcionales completos siguen en OpenSpec.

## Convenciones acordadas

- Los nombres de campos de los mensajes se escriben en inglés.
- Las fechas y horas del evento usan ISO 8601 con desplazamiento UTC explícito.
- Los precios en ARS son cadenas decimales con dos posiciones, por ejemplo
  `"45000.00"`.
- Los identificadores de los ejemplos son ilustrativos.
- Los servicios protegidos validan localmente un JWT RS256. Identidad emite
  `sub` con el ID del usuario, `roles` y `exp` con vencimiento a 30 minutos.
  Los roles son `CLIENTE`, `EVENT_OWNER` y `ADMINISTRADOR`.
- No se comparten tablas entre servicios. El `correlationId` del proceso de
  publicación es distinto del identificador de cada solicitud HTTP de bitácora.

## 1. Publicación e inicialización

### Comando de inicialización

**Emisor:** Eventos. **Receptor:** Entradas/Ventas. **Medio:** RabbitMQ.

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "attemptId": "att-001",
  "correlationId": "pub-001",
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

`eventId + configurationVersion` identifica la inicialización. El
`attemptId` identifica el intento; `correlationId` identifica el proceso de
publicación de esa versión. Un asiento se identifica por zona y número dentro
del evento y la versión; la cantidad numerada se deriva de la lista.

### Resultado de inicialización

**Emisor:** Entradas/Ventas. **Receptor:** Eventos. **Medio:** RabbitMQ.

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1,
  "attemptId": "att-001",
  "correlationId": "pub-001",
  "status": "SUCCESS",
  "reason": null,
  "message": null
}
```

| `status` | `reason` | `message` |
|---|---|---|
| `SUCCESS` | `null` | `null` |
| `REJECTED` | Código obligatorio | Descripción o `null` |
| `TECHNICAL_ERROR` | Código obligatorio | Descripción o `null` |

`reason` y `message` siempre están presentes. `EXISTING_SALES` identifica el
rechazo por ventas existentes. Los demás motivos previstos incluyen
configuración inválida, versión obsoleta y error técnico. El catálogo completo
y las transiciones ante rechazos distintos de
configuración inválida están **pendientes**.

- Eventos solo aplica el resultado correspondiente a la versión y el intento
  pendientes. La falta de respuesta no confirma ni éxito ni rechazo.
- La inicialización es íntegra. Una versión nueva sin ventas sustituye la
  configuración operativa; si no puede aplicarse íntegramente, conserva la
  anterior. Con ventas se rechaza sin modificar inventario ni compras.
- Una inicialización exitosa no se repite: Entradas/Ventas devuelve su resultado
  histórico con el `attemptId` recibido. Una versión anterior no se reactiva.
  Los rechazos permanentes registrados se devuelven sin reevaluación; un error
  transitorio no es resultado definitivo de la versión.
- El reintento manual conserva evento, versión y correlación, pero usa un nuevo
  `attemptId`. Si la inicialización ya fue exitosa, Entradas/Ventas devuelve
  el éxito histórico asociado al nuevo `attemptId`, sin repetir sus efectos.
  Una respuesta perdida puede recuperarse mediante ese reintento.
  Queda **pendiente** acordar cómo se detecta la falta de respuesta y cómo se
  garantiza la entrega del resultado antes de integrar.
- Las reentregas y reintentos automáticos conservan evento, versión e
  `attemptId`. Las reentregas no reinician ni amplían el límite de hasta tres
  reintentos automáticos previsto en OpenSpec.

### Notificación de publicación efectiva

**Emisor:** Eventos. **Receptor:** Entradas/Ventas. **Medio:** RabbitMQ.

```json
{
  "eventId": "evt-001",
  "configurationVersion": 1
}
```

Eventos registra el cambio a `PUBLICADO` y la notificación en su outbox de
forma consistente. Inicializar por sí solo no habilita ventas. Entradas/Ventas procesa la notificación de
forma idempotente: un duplicado o una llegada tardía no habilita una versión
obsoleta ni reabre ventas cerradas. Las compras tampoco se aceptan desde el
inicio del evento.

Se acepta una demora en la que Eventos muestra `PUBLICADO` pero Entradas/Ventas
todavía no habilitó disponibilidad ni compras. **Tensión pendiente de revisión
en OpenSpec:** la spec de disponibilidad describe que una consulta de un
evento publicado y futuro devuelve sus asientos y cupos. Este contrato mantiene
el acuerdo posterior; OpenSpec no se modificó.

## 2. Cierre efectivo de ventas

**Emisor:** Eventos. **Receptor:** Entradas/Ventas. **Medio:** HTTP interno.

Eventos verifica que quien solicita sea el propietario o un Administrador.
Entradas/Ventas valida la firma y el vencimiento del JWT, el rol `EVENT_OWNER`
o `ADMINISTRADOR` y la credencial de servicio. La misma credencial se configura
por entorno en ambos servicios; no se incluye en el repositorio ni en registros.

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

Las respuestas `400`, `404` y `409` indican que esa solicitud no cerró las
ventas. En una repetición explícita para la misma versión operativa ya cerrada,
Entradas/Ventas devuelve `200 CLOSED` sin reabrir ventas. Una versión que dejó
de ser operativa recibe `409 CONFIGURATION_VERSION_MISMATCH`.

Entradas/Ventas coordina compra y cierre: si se confirma una compra primero,
se rechaza el cierre; si se confirma el cierre primero, se rechaza la compra.
Tras confirmar el cierre, no se aceptan compras posteriores para esa versión.
Solo con `200 CLOSED` Eventos oculta el evento y lo devuelve a `BORRADOR`; sin
esa confirmación conserva `PUBLICADO`.

Eventos usa un timeout configurable, inicialmente de cinco segundos. Un timeout
o una respuesta técnica `500`/`503` no confirman que el cierre haya fallado.
Eventos responde al solicitante con `503`:

```json
{
  "code": "SALES_CLOSE_UNCONFIRMED",
  "message": "No se pudo confirmar el cierre de ventas.",
  "correlationId": "req-001"
}
```

No se reintenta automáticamente. Una solicitud explícita posterior puede
confirmar el cierre con `200 CLOSED`, conforme a la regla de repetición.

### Rechazos en la API pública de despublicación

Eventos usa códigos públicos propios, independientes de los códigos internos.
Los nombres describen el recurso o la condición de negocio sin revelar
detalles de Entradas/Ventas. `correlationId` identifica la solicitud pública.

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

Se acordaron eventos JSON de inicio y cierre con `correlationId` y `eventType`;
los valores de tipo son `INICIADA` y `CIERRE`.

| Evento | Información necesaria |
|---|---|
| Inicio | Correlación, servicio, método, ruta sin query sensible y momento de recepción. |
| Cierre | La misma correlación, resultado de autenticación, código HTTP, duración y usuario/rol si existe. |

**Ejemplos propuestos, pendientes de aprobación:**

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

Los dos eventos de una misma solicitud HTTP usan el mismo `correlationId`.
Una llamada HTTP interna es otra solicitud y debe distinguirse de la solicitud
que la originó. La forma de relacionar ambas correlaciones queda pendiente;
ningún campo de relación se da por aprobado.

Bitácora deduplica por correlación y tipo y asocia los eventos aunque lleguen
fuera de orden. Los eventos no contienen cuerpos, contraseñas ni tokens.
Publisher confirm no equivale a persistencia central. Un inicio sin cierre
puede identificarse como incompleto sin inferir que falló el negocio.

**Pendiente antes de integrar:** aprobar los ejemplos, nombres y tipos de
campos, valores de resultado de autenticación y propagación o relación de
correlaciones entre solicitudes distintas.

## 4. Disponibilidad, compra y tickets

**Cliente → Entradas/Ventas. Medio:** HTTP.

- **Disponibilidad pública:** devuelve versión, precios, asientos y cupos
  disponibles para la venta. Es informativa; una compra vuelve a validar la
  disponibilidad y el precio autoritativo.
- **Compra:** `POST /api/v1/purchases`, con `Idempotency-Key` por Cliente.
  Solicita asientos o cantidades de zonas de un único evento y la versión
  vigente. Una compra exitosa devuelve ID de compra, total calculado y tickets
  con nombre, fecha/hora, ubicación, asiento o zona y precio pagado.
- La compra es íntegra: un ítem indisponible o pago rechazado no produce compra
  parcial ni modifica inventario. La respuesta por indisponibilidad identifica
  los ítems en conflicto. La clave repetida con el mismo contenido recupera el
  resultado; con contenido diferente se rechaza por conflicto.
- **Historial y detalle:** el Cliente consulta únicamente sus compras y tickets;
  el historial es paginado y descendente por fecha. Una compra ajena responde
  `404`.

**Pendiente antes de integrar:** rutas exactas de disponibilidad, historial y
detalle; ejemplos de solicitud y respuesta, identificadores públicos de
asientos, errores y formato de paginación.

## 5. Pendientes de revisión conjunta de OpenSpec

Los siguientes acuerdos posteriores aún deben contrastarse e incorporarse a
OpenSpec con autorización: notificación de publicación efectiva y demora de
disponibilidad; reemplazo íntegro de configuración; resultados históricos y
reintento manual; cierre HTTP interno con JWT y credencial de servicio.
