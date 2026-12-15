# Ticketera - Datos para pruebas

## 1. Consideraciones generales


- Los UUID corresponden al identificador de usuario en `ms-identidad`.
- Los roles se obtuvieron de la BD `ticketera_identidad`.
- No se incluyen contraseñas, hashes, JWT ni tokens de servicio.
- Los usuarios con rol `EVENT_OWNER` también tienen el rol `CLIENTE`.
- Los datos están destinados a las pruebas de los servicios mediante Postman/API.

##  2. Administración
Dentro del archivo **`.env`** se encuentran:

- Las credenciales de acceso a PostgreSQL y RabbitMQ.
- Las claves de autenticación JWT.
- Los tokens para la comunicación interna entre microservicios.
- Los datos para el aprovisionamiento del administrador inicial.
- Las direcciones HTTP de los servicios utilizados por `ms-recomendaciones`.

## 3. Usuarios registrados

| N.º | UUID | Email | Roles |
|---:|---|---|---|
| 1 | `71d9ea2e-c34f-46ae-9856-89c667fc26fd` | admin@ticketera.local | ADMINISTRADOR |
| 2 | `fafe6b1e-0bcb-4491-ab61-de185ef5cf24` | ana-sosa@gmail.com | CLIENTE |
| 3 | `69b73801-717b-427c-944e-82dbfecbe9dc` | bruno.lara@yahoo.com | CLIENTE, EVENT_OWNER |
| 4 | `5a06cfda-e84e-430b-b63d-557e1728e2ba` | carlacarla.vega@icloud.com | CLIENTE, EVENT_OWNER |
| 5 | `4c7e9fb2-aac4-4fb1-a1a8-40498c10571f` | cliente.prueba@example.com | CLIENTE |
| 6 | `ca409dad-4d56-4950-8144-db9f3739d667` | comprador.prueba@ticketera.local | CLIENTE |
| 7 | `10cdd905-3e45-4eab-a80d-7a6f4773fe2f` | customer_1796509525@ticketera.local | CLIENTE |
| 8 | `93da2ccc-6d3c-410f-9c6f-9dbafb102090` | elena.rios@outlook.com | CLIENTE, EVENT_OWNER |
| 9 | `28e2412b-ff55-409b-84b8-39d886a8628d` | eventowner_1796509671@ticketera.local | CLIENTE, EVENT_OWNER |
| 10 | `bf991f6e-8130-4a20-95c6-777ce52664fb` | hugo.soto@outlook.com | CLIENTE |
| 11 | `eaa50f2b-9471-4d99-89db-af19bb3c91de` | juan_perez@gmail.com | CLIENTE |
| 12 | `45f1b06e-0967-4f13-8400-9985e4722a7d` | leo.ruiz@gmail.com | CLIENTE, EVENT_OWNER |
| 13 | `7dc44d05-6248-4a35-bc90-4af6a35e70ae` | luis-lopez@outlook.com | CLIENTE |
| 14 | `798ab70e-4a59-4a9a-b087-6a33935d3ec4` | nora_vera@gme.com | CLIENTE |
| 15 | `f6d6c206-b298-48de-a06a-90e5aec9b251` | organizador.prueba@example.com | CLIENTE, EVENT_OWNER |
| 16 | `3371172e-6070-48f8-92fa-7e9757a1f9a1` | owner.e2e@ticketera.local | CLIENTE, EVENT_OWNER |
| 17 | `ee286986-4f52-4607-914a-7aef0f530105` | owner.integration.1796522812@ticketera.local | CLIENTE, EVENT_OWNER |
| 18 | `bd80a785-5680-47b7-bc6b-c6174dc2a371` | test123@ticketera.local | CLIENTE |
| 19 | `953452a6-9a15-4b06-96d6-86af55fa15c2` | testcustomer+1796509410@ticketera.local | CLIENTE |
| 20 | `400b79cd-d1a5-4e4a-af58-61de80851065` | tomas-cruz@icloud.com | CLIENTE |

## 4. Distribución por roles

| Rol | Cantidad |
|---|---:|
| ADMINISTRADOR | 1 |
| CLIENTE únicamente | 11 |
| CLIENTE + EVENT_OWNER | 8 |
| Total de usuarios | 20 |

## 5. Usuarios con compras registradas

Se identificaron cuatro compras persistidas en `ticketera_ventas`, correspondientes a tres clientes.

| Cliente | UUID | Compras | Eventos distintos |
|---|---|---:|---:|
| Luis López | `7dc44d05-6248-4a35-bc90-4af6a35e70ae` | 2 | 1 |
| Juan Pérez | `eaa50f2b-9471-4d99-89db-af19bb3c91de` | 1 | 1 |
| Ana Sosa | `fafe6b1e-0bcb-4491-ab61-de185ef5cf24` | 1 | 1 |

### 5.1 Detalle de compras

| Cliente | Purchase ID | Evento | Importe | Entradas |
|---|---|---|---:|---:|
| Luis López | `pur-5b2d1cc2` | `evt-70b66547` | $160.000 | 2 |
| Luis López | `pur-558c99cd` | `evt-70b66547` | $120.000 | 2 |
| Juan Pérez | `pur-4765f059` | `evt-508bfc3d` | $20.000 | 2 |
| Ana Sosa | `pur-8931e6a0` | `evt-508bfc3d` | $20.000 | 1 |

**Totales registrados:**
- 4 compras.
- 3 clientes compradores.
- 7 entradas.
- 2 eventos distintos.
- Importe total: $320.000.

**Observación:** Luis López realizó dos compras diferentes del mismo evento. Si se consulta su historial de eventos para recomendaciones, el evento debe considerarse una sola vez cuando el criterio sea recuperar eventos distintos.

## 6. Eventos asociados a las compras

| Event ID | Nombre | Categoría | Estado |
|---|---|---|---|
| `evt-70b66547` | Concierto Navideño de Música Clásica | MUSICA | PUBLICADO |
| `evt-508bfc3d` | Evento de prueba de concurrencia | MUSICA | PUBLICADO |

## 7. Usuarios sin compras registradas

Los siguientes 17 usuarios no presentan compras en la consulta realizada:

| UUID | Usuario |
|---|---|
| 71d9ea2e-c34f-46ae-9856-89c667fc26fd | admin@ticketera.local |
| 69b73801-717b-427c-944e-82dbfecbe9dc | bruno.lara@yahoo.com |
| 5a06cfda-e84e-430b-b63d-557e1728e2ba | carlacarla.vega@icloud.com |
| 4c7e9fb2-aac4-4fb1-a1a8-40498c10571f | cliente.prueba@example.com |
| ca409dad-4d56-4950-8144-db9f3739d667 | comprador.prueba@ticketera.local |
| 10cdd905-3e45-4eab-a80d-7a6f4773fe2f | customer_1796509525@ticketera.local |
| 93da2ccc-6d3c-410f-9c6f-9dbafb102090 | elena.rios@outlook.com |
| 28e2412b-ff55-409b-84b8-39d886a8628d | eventowner_1796509671@ticketera.local |
| bf991f6e-8130-4a20-95c6-777ce52664fb | hugo.soto@outlook.com |
| 45f1b06e-0967-4f13-8400-9985e4722a7d | leo.ruiz@gmail.com |
| 798ab70e-4a59-4a9a-b087-6a33935d3ec4 | nora_vera@gme.com |
| f6d6c206-b298-48de-a06a-90e5aec9b251 | organizador.prueba@example.com |
| 3371172e-6070-48f8-92fa-7e9757a1f9a1 | owner.e2e@ticketera.local |
| ee286986-4f52-4607-914a-7aef0f530105 | owner.integration.1796522812@ticketera.local |
| bd80a785-5680-47b7-bc6b-c6174dc2a371 | test123@ticketera.local |
| 953452a6-9a15-4b06-96d6-86af55fa15c2 | testcustomer+1796509410@ticketera.local |
| 400b79cd-d1a5-4e4a-af58-61de80851065 | tomas-cruz@icloud.com |


## 8. Categorías existentes en el catálogo

Las categorías identificadas en los eventos son:

- `CONFERENCIAS`
- `DEPORTES`
- `MUSICA`
- `TEATRO`

## 9. Observaciones para las pruebas

- Los UUID permiten identificar a los usuarios en las operaciones que requieren explícitamente un identificador de cliente.
- Para los flujos autenticados, la identidad del cliente se obtiene mediante el JWT, según el contrato del endpoint.
- Hay usuarios con rol `CLIENTE`, usuarios con `CLIENTE + EVENT_OWNER` y un usuario `ADMINISTRADOR`, lo que permite probar distintos perfiles de autorización.
- Hay tres clientes con compras registradas y otros clientes sin compras, útiles para comprobar el comportamiento del historial.
- No se identificaron preferencias de usuario persistidas en la BD de Identidad.
