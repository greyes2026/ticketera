# Spec Delta

## Purpose

Define el registro, autenticación y administración de roles que habilita el acceso autorizado a los servicios del MVP.

## ADDED Requirements

### Requirement: Registro público de Clientes
El sistema SHALL permitir el registro público de una cuenta con correo normalizado y contraseña válida, asignando únicamente el rol `CLIENTE`.

#### Scenario: Registro exitoso
- **WHEN** se recibe correo y contraseña que cumplen las reglas contractuales
- **THEN** crea la cuenta y responde `201` con identificador, correo y roles sin credenciales sensibles

#### Scenario: Correo ya registrado
- **WHEN** el correo normalizado coincide con una cuenta existente
- **THEN** rechaza el registro con `409 EMAIL_ALREADY_REGISTERED`

### Requirement: Emisión de JWT
El sistema SHALL emitir un JWT RS256 con `sub`, `roles` y `exp` de treinta minutos después de credenciales válidas.

#### Scenario: Login válido
- **WHEN** el correo normalizado y contraseña corresponden a una cuenta
- **THEN** devuelve `200` con `accessToken`, `tokenType` y `expiresIn`

#### Scenario: Login inválido
- **WHEN** el correo no existe o la contraseña es incorrecta
- **THEN** devuelve `401 INVALID_CREDENTIALS`

### Requirement: Administración del rol EVENT_OWNER
La operación sobre el rol `EVENT_OWNER` SHALL requerir un administrador y SHALL conservar el rol `CLIENTE`.

#### Scenario: Asignación o revocación idempotente
- **WHEN** un administrador asigna o revoca `EVENT_OWNER`
- **THEN** responde `200` con los roles resultantes aunque la operación ya estuviera aplicada

### Requirement: Búsqueda administrativa de clientes
El sistema SHALL permitir a un usuario autenticado con rol administrativo consultar clientes por coincidencia exacta de correo electrónico. La búsqueda SHALL devolver únicamente cuentas con rol `CLIENTE` y SHALL excluir contraseñas y hashes de la respuesta.

#### Scenario: Consulta exacta válida
- **WHEN** un administrador autenticado envía `GET /api/v1/users?email={email}` con un correo coincidente con una cuenta `CLIENTE`
- **THEN** responde `200` con los datos básicos del cliente, sin contraseñas ni hashes.

#### Scenario: Acceso no autorizado
- **WHEN** se solicita la búsqueda sin autenticación o con un usuario que no posee rol administrativo
- **THEN** el sistema rechaza la solicitud.

#### Scenario: Sin coincidencia exacta de cliente
- **WHEN** el correo no coincide exactamente con una cuenta `CLIENTE`
- **THEN** el sistema no devuelve ninguna cuenta.

#### Scenario: Intento de listado o búsqueda parcial
- **WHEN** se intenta listar cuentas o realizar una búsqueda parcial
- **THEN** el sistema rechaza la solicitud.