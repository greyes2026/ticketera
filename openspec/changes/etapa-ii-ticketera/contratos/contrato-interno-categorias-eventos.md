# Contrato interno de consulta batch de categorías de eventos

**Servicio proveedor:** `ms-eventos`
**Servicio consumidor:** `ms-recomendaciones`

## 1. Objetivo

Permitir que `ms-recomendaciones` obtenga las categorías de los eventos incluidos en el historial de compras de un cliente.

La consulta debe resolver también eventos históricos: no debe filtrar por estado de publicación ni por fecha. El endpoint público del catálogo no sustituye este contrato, porque un evento comprado puede haber dejado de ser público o futuro.

## 2. Endpoint

```http
POST /api/v1/internal/events/categories
```

## 3. Autenticación

La ruta se autoriza exclusivamente mediante el encabezado `X-Service-Token`.

- Un JWT de usuario no sustituye al token de servicio.
- La comparación del token debe realizarse en tiempo constante o mediante un mecanismo equivalente.
- El valor del token no debe registrarse en logs.
- La autorización se limita a esta ruta interna y no debe modificar la seguridad de las rutas existentes de `ms-eventos`.

## 4. Solicitud

Encabezados:

```http
X-Service-Token: <service-token>
Content-Type: application/json
```

Cuerpo:

```json
{
  "eventIds": ["evt-1", "evt-2"]
}
```

`eventId` y `categoryId` son cadenas (`string`) no vacías. Los valores de ejemplo son ilustrativos; no establecen un formato literal para los identificadores.

Reglas de validación del endpoint:

- `eventIds` debe contener entre 1 y 20 identificadores.
- No se admiten identificadores nulos, vacíos ni duplicados.
- No se admiten elementos nulos en la lista.
- El servicio debe consultar los eventos solicitados sin aplicar filtros por publicación, estado ni fecha.

### Validación previa en `ms-recomendaciones`

El contrato de Ventas ya establece que el endpoint devuelve identificadores únicos y como máximo 20, y que un historial vacío se representa con `eventIds: []`. `ms-recomendaciones` valida que la respuesta recibida cumpla ese contrato antes de invocar el endpoint batch; esta comprobación del consumidor no modifica ni amplía las obligaciones de `ms-ventas`.

- Una respuesta válida contiene la propiedad `eventIds` y su valor es una lista de cero a 20 cadenas no nulas ni vacías, sin duplicados.
- Si la lista contiene entre 1 y 20 identificadores, se continúa con la consulta batch.
- Si la lista está vacía, se aplica el caso de la sección 8.
- Si la respuesta HTTP de Ventas es exitosa, pero el payload no tiene la estructura esperada o incumple los invariantes del contrato de Ventas, se considera que no se obtuvo un historial utilizable. Esto incluye que falte la propiedad `eventIds`, que su valor sea `null` o que no sea una lista, así como que la lista contenga duplicados, identificadores nulos/vacíos o más de 20 elementos. En estos casos no se invoca la API batch, se aplica `FALLBACK` con `historyAvailable: false` y no se aplica exclusión de compras, porque no se dispone de un historial utilizable.

No se deben corregir silenciosamente duplicados, descartar identificadores inválidos ni truncar una lista que exceda 20. Esta validación del consumidor verifica el cumplimiento del contrato ya establecido por Ventas; no introduce nuevas reglas para el proveedor ni reemplaza la validación que debe realizar `ms-ventas` al construir su respuesta.

## 5. Respuesta exitosa

`200 OK`

```json
{
  "categories": [
    {
      "eventId": "evt-1",
      "categoryId": "MUSICA"
    },
    {
      "eventId": "evt-2",
      "categoryId": "DEPORTES"
    }
  ]
}
```

La respuesta contiene los eventos cuya categoría pudo resolverse. Un evento inexistente o cuya categoría no pueda resolverse puede omitirse de la respuesta.

Un `categoryId` nulo o vacío en un elemento estructuralmente válido no es un error de deserialización: significa que la categoría de ese evento no pudo resolverse y, por tanto, la resolución del lote es incompleta.

### Interpretación de la respuesta por `ms-recomendaciones`

Se distinguen dos situaciones:

**Resolución incompleta (respuesta estructuralmente válida):**
- Falta en `categories` alguno de los `eventId` solicitados.
- Un elemento corresponde a un `eventId` solicitado, pero su `categoryId` es nulo o vacío.

Estos casos significan que no se pudo resolver toda la información necesaria. No habilitan scoring personalizado y provocan `FALLBACK`.

**Payload inválido:**
- El JSON no puede deserializarse o no tiene la estructura esperada.
- Falta la propiedad `categories` o no es una colección.
- Un elemento es nulo o no tiene un `eventId` válido.
- Un elemento contiene un `eventId` que no fue solicitado.
- La respuesta contiene más de una entrada para el mismo `eventId`.

Estos casos tampoco habilitan scoring personalizado y provocan `FALLBACK`.

`ms-recomendaciones` debe validar la estructura y la correspondencia de los identificadores antes de utilizar las categorías. Un `categoryId` nulo o vacío se trata como categoría no resuelta, no como una categoría válida.

## 6. Reglas de consumo en `ms-recomendaciones`

1. `ms-recomendaciones` obtiene primero el historial mediante la API interna de Ventas.
2. Si Ventas devuelve una lista no vacía y válida, solicita sus categorías mediante este endpoint batch.
3. Solo puede ejecutar el scoring personalizado si logra resolver una categoría no vacía para todos los `eventId` recibidos de Ventas.
4. No se permite personalización parcial.
5. Si la resolución es incompleta o el payload batch es inválido, `ms-recomendaciones` utiliza `FALLBACK`.
6. Si la llamada batch presenta timeout, error de conexión o respuesta HTTP de error (incluido un `4xx`), `ms-recomendaciones` utiliza `FALLBACK`.
7. Si Ventas respondió correctamente y su payload de historial es válido, estos fallos mantienen `historyAvailable: true`, porque ese campo informa exclusivamente si se obtuvo correctamente el historial de Ventas.
8. `ms-recomendaciones` no debe reintentar, sanear ni transformar un lote inválido para intentar convertirlo en una consulta válida. La respuesta de Ventas debe cumplir su propio contrato; si no lo hace, se aplica el tratamiento de payload inválido de la sección 4.

## 7. Fallback cuando las categorías no se resuelven

Cuando Ventas respondió correctamente con un payload válido, pero la resolución de categorías es incompleta, el payload batch es inválido o la llamada batch falla:

- `source = FALLBACK`.
- `historyAvailable = true`.
- Se excluyen los candidatos cuyos `eventId` estén incluidos en la respuesta válida de Ventas.
- Los candidatos restantes se ordenan por `startsAt ASC` y luego `eventId ASC`.
- Se devuelven hasta `limit` candidatos, o todos los disponibles si hay menos. Se utiliza el `limit` ya validado por la API de recomendaciones (default 5, rango inclusivo 1..20); este contrato no redefine su validación.

Cuando Ventas devuelve un historial válido, la exclusión se aplica a los identificadores efectivamente devueltos, hasta un máximo de 20. No se excluyen ni se garantiza excluir compras anteriores que no estén incluidas en esa respuesta. Esta limitación es distinta del fallo o invalidez de Ventas: en esos casos no se aplica exclusión alguna porque no hay historial utilizable.

Si la propia respuesta de Ventas es inválida, se aplica `FALLBACK` con `historyAvailable = false` y no se aplica exclusión de compras, porque `ms-recomendaciones` no dispone de un historial utilizable.

## 8. Historial vacío

Si Ventas responde correctamente con:

```json
{
  "eventIds": []
}
```

Entonces:

- No se invoca este endpoint batch, porque no hay identificadores que consultar.
- No hay categorías que resolver; el historial vacío no es una resolución incompleta.
- `ms-recomendaciones` aplica directamente `FALLBACK`.
- `historyAvailable = true`.
- No hay identificadores que excluir.
- Los candidatos públicos del catálogo se ordenan por `startsAt ASC` y luego `eventId ASC`.
- Se devuelven hasta `limit` candidatos, o todos los disponibles si hay menos.

## 9. Separación y prioridad de errores de las dependencias

El orden lógico de obtención de datos es:

1. Consultar el historial de Ventas.
2. Si Ventas responde correctamente con una lista no vacía y válida, consultar el batch de categorías.
3. Obtener los candidatos mediante la API pública del catálogo de Eventos.
4. Aplicar scoring o fallback según la disponibilidad y validez de las dependencias.

La consulta batch solo se realiza cuando existe un historial válido y no vacío. El resultado final requiere que la API pública del catálogo haya respondido correctamente.

Los fallos de este endpoint batch no deben confundirse con los fallos de la API pública del catálogo.

| Dependencia | Situación | Comportamiento de `ms-recomendaciones` |
|---|---|---|
| Ventas | Timeout, error de conexión o respuesta HTTP de error | `FALLBACK`; `historyAvailable: false`; no se aplica exclusión de compras porque no hay historial utilizable |
| Ventas | HTTP exitoso con payload inválido o que incumple su contrato (incluidos `eventIds` ausente, `null` o con tipo distinto de lista) | `FALLBACK`; `historyAvailable: false`; no se invoca el batch y no se aplica exclusión de compras porque no hay historial utilizable |
| Ventas | HTTP 200 con `eventIds: []` | No se invoca el batch; `FALLBACK`; `historyAvailable: true`; no hay IDs que excluir |
| API batch de categorías | Resolución incompleta, payload inválido, timeout, error de conexión o HTTP de error (incluido 4xx/5xx) | `FALLBACK`; `historyAvailable: true` si Ventas respondió correctamente con un payload válido; se excluyen los IDs devueltos por Ventas |
| API pública del catálogo | Timeout, error de conexión o HTTP 5xx | `503 Service Unavailable` |
| API pública del catálogo | HTTP de error distinto de 5xx o payload inválido/inesperado | `502 Bad Gateway` |

El resultado de la API pública del catálogo tiene prioridad sobre cualquier fallback originado por Ventas o por la consulta batch de categorías. Esto incluye el caso en que Ventas haya fallado (timeout, conexión, HTTP de error o payload inválido): si además falla el catálogo público, `ms-recomendaciones` responde `503` o `502`, según corresponda, y no devuelve una respuesta exitosa `FALLBACK`. Si el catálogo responde correctamente, se conserva el `FALLBACK` que corresponda al estado de Ventas (`historyAvailable: false` cuando el historial no fue utilizable).

Los errores `401` o `403` de la API batch indican un problema de autenticación/autorización entre servicios; desde el punto de vista del contrato funcional de `ms-recomendaciones`, se degradan a `FALLBACK` con `historyAvailable: true` si el historial de Ventas fue válido. La implementación debe distinguirlos de errores de validación `4xx` y de fallos `5xx` en logs y métricas, sin registrar secretos.

Una falla de la API pública del catálogo nunca debe ocultarse como un resultado `FALLBACK`.

## 10. Alcance y compatibilidad

- El contrato existente de Ventas no cambia: continúa devolviendo únicamente `eventIds`, con su límite máximo de 20.
- La exclusión de compras queda limitada a los `eventId` devueltos por Ventas; no se garantiza excluir compras anteriores que no estén en esa respuesta.
- La estrategia y el alcance de caché del catálogo no cambian.
- `ms-recomendaciones` consume ambas APIs mediante HTTP; no accede directamente a repositorios, clases internas ni bases de datos de otros servicios.
- Este contrato no introduce una base de datos propia, una réplica persistente del catálogo, mensajería ni precálculo para recomendaciones.

## 11. Aspectos no definidos por esta decisión

Este acuerdo no especifica los códigos HTTP particulares que `ms-eventos` devolverá ante cada tipo de solicitud inválida ni el formato de sus respuestas de error. Esos detalles deberán definirse al diseñar la implementación, sin alterar las reglas funcionales y de seguridad establecidas aquí.
