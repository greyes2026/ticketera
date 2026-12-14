# Spec Delta

## ADDED Requirements

### Requirement: Consulta interna acotada de eventos adquiridos
Ventas SHALL exponer `GET /api/v1/internal/clients/{clientId}/purchased-events` para devolver hasta `maxEvents` identificadores únicos de eventos comprados por el cliente, sin exponer compras completas, importes, tickets, asientos ni zonas.

#### Scenario: Historial con compras
- **WHEN** se consulta el historial de un cliente con compras
- **THEN** responde `200 OK` con `{"eventIds":[...]}` en orden de compra más reciente primero y hasta `maxEvents` identificadores únicos

#### Scenario: Historial sin compras
- **WHEN** se consulta el historial de un cliente sin compras
- **THEN** responde `200 OK` con `{"eventIds":[]}`

#### Scenario: Un evento aparece en compras distintas
- **WHEN** varias compras del cliente contienen el mismo `eventId`
- **THEN** el endpoint devuelve ese identificador una sola vez, conservando la aparición más reciente

#### Scenario: Compras con igual fecha
- **WHEN** dos o más compras tienen el mismo `purchasedAt`
- **THEN** el endpoint no establece un orden contractual secundario entre ellas

#### Scenario: Páginas con identificadores repetidos
- **WHEN** una página de compras no contiene suficientes `eventId` distintos para alcanzar `maxEvents`
- **THEN** el endpoint continúa recorriendo compras paginadas hasta alcanzar el límite o agotar el historial

#### Scenario: Consulta sin cargar datos innecesarios
- **WHEN** el endpoint lee el historial para formar la respuesta
- **THEN** obtiene únicamente los datos necesarios para ordenar y devolver `eventId`, sin cargar las entidades completas de compra ni su colección de tickets

### Requirement: Validación del límite de historial
El parámetro opcional `maxEvents` SHALL tener valor predeterminado `5` y aceptar únicamente valores entre `1` y `20`, inclusive.

#### Scenario: Límite predeterminado
- **WHEN** la solicitud omite `maxEvents`
- **THEN** el endpoint devuelve como máximo `5` identificadores únicos

#### Scenario: Límite válido explícito
- **WHEN** la solicitud especifica `maxEvents` entre `1` y `20`
- **THEN** el endpoint usa ese límite para la cantidad máxima de identificadores únicos

#### Scenario: Límite inválido
- **WHEN** `maxEvents` vale `0`, es negativo o supera `20`
- **THEN** el endpoint responde `400 Bad Request` sin corregir ni limitar silenciosamente el valor

### Requirement: Autorización exclusiva por token de servicio
La ruta de historial SHALL estar excluida del filtro JWT de autenticación de usuarios y autorizarse exclusivamente mediante `X-Service-Token`, sin aceptar JWT de usuario como sustituto; esta autorización SHALL limitarse a la ruta nueva y no alterar las reglas de seguridad existentes.

#### Scenario: Token de servicio válido
- **WHEN** la solicitud presenta un `X-Service-Token` válido
- **THEN** el endpoint puede procesar la consulta sin pasar por el filtro JWT de autenticación de usuarios ni requerir JWT de usuario

#### Scenario: Token ausente o inválido
- **WHEN** falta `X-Service-Token` o su valor no es válido
- **THEN** el endpoint responde `401 Unauthorized`

#### Scenario: JWT sin token de servicio
- **WHEN** la solicitud presenta un JWT de usuario válido, pero no presenta un `X-Service-Token` válido
- **THEN** el endpoint responde `401 Unauthorized`

#### Scenario: Validación y tratamiento del secreto
- **WHEN** se compara o registra información de autenticación de la ruta
- **THEN** la comparación del token se realiza en tiempo constante o equivalente y su valor no se registra en logs

#### Scenario: Protección de rutas existentes
- **WHEN** se añade autorización para la ruta de historial
- **THEN** se preserva el alcance actual de JWT, el comportamiento de `POST /api/v1/purchases`, el cierre de ventas y la denegación por defecto de las demás rutas

### Requirement: Error interno del historial
Ventas SHALL reportar los errores internos inesperados del endpoint de historial como `500 Internal Server Error`.

#### Scenario: Error inesperado al consultar el historial
- **WHEN** ocurre un error interno inesperado al procesar la solicitud
- **THEN** el endpoint responde `500 Internal Server Error`
