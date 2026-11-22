# Spec Delta

## Purpose

Define cómo las personas se registran y autentican, cómo se aplican los roles de la plataforma y cómo se crea de forma segura la cuenta inicial de administración.

## ADDED Requirements

### Requirement: Client registration
El sistema MUST permitir el registro autónomo de clientes con una dirección de correo única normalizada y una contraseña. Cada cuenta nueva MUST recibir el rol `CLIENTE` y no debe recibir otros roles por el contenido del request.

#### Scenario: Successful client registration
- **WHEN** una persona envía `POST /api/v1/auth/register` con `{"email":"persona@example.test","password":"contraseña"}` y el correo no está registrado
- **THEN** Identidad responde `201 Created` con `userId`, el correo normalizado y `roles: ["CLIENTE"]`, sin credenciales sensibles

#### Scenario: Email already registered
- **WHEN** una persona envía `POST /api/v1/auth/register` con un correo que ya está registrado, ignorando diferencias de mayúsculas o espacios normalizados
- **THEN** Identidad responde `409` con el código `EMAIL_ALREADY_REGISTERED` y el mensaje `Ya existe una cuenta registrada con ese correo electrónico.`
- **AND** no crea otra cuenta

#### Scenario: Invalid registration request
- **WHEN** una persona envía datos de registro ausentes o que incumplen las reglas de correo o contraseña a `POST /api/v1/auth/register`
- **THEN** Identidad responde `400` con el código `INVALID_REQUEST` y no crea una cuenta
- **AND** el error incluye `message: "Solicitud inválida."` y el `correlationId` de la solicitud

### Requirement: Stateless access tokens
El sistema MUST autenticar credenciales válidas mediante JWT de acceso stateless con los claims `sub`, `roles` y `exp`, y vencimiento de 30 minutos. El claim `roles` MUST ser un array de cadenas sin duplicados; su orden MUST carecer de significado y los servicios MUST compararlo como conjunto. Los servicios MUST poder validar el token localmente sin consultar Identidad en cada solicitud. Las solicitudes protegidas MUST enviar el token en la cabecera `Authorization` con esquema Bearer.

#### Scenario: Successful login
- **WHEN** un usuario envía `POST /api/v1/auth/login` con `{"email":"persona@example.test","password":"contraseña"}` y credenciales válidas
- **THEN** Identidad responde `200 OK` con `accessToken`, `tokenType: "Bearer"` y `expiresIn: 1800`, y el JWT contiene los roles vigentes y vence en 30 minutos

#### Scenario: Role claim is an unordered set
- **WHEN** dos JWT válidos del mismo usuario contienen `roles: ["CLIENTE", "EVENT_OWNER"]` y `roles: ["EVENT_OWNER", "CLIENTE"]`, respectivamente
- **THEN** los servicios interpretan ambos claims como el mismo conjunto de roles
- **AND** Identidad no emite valores de rol duplicados en el claim

#### Scenario: Invalid credentials
- **WHEN** un usuario envía credenciales incorrectas a `POST /api/v1/auth/login`
- **THEN** Identidad responde `401` con el código `INVALID_CREDENTIALS` y el mensaje `Correo electrónico o contraseña inválidos.`
- **AND** usa ese mismo mensaje tanto para correo inexistente como para contraseña incorrecta, no emite un token e incluye el `correlationId` de la solicitud

#### Scenario: Invalid login request
- **WHEN** un usuario envía datos ausentes o que incumplen las reglas de correo o contraseña a `POST /api/v1/auth/login`
- **THEN** Identidad responde `400` con el código `INVALID_REQUEST` y no emite un token
- **AND** el error incluye `message: "Solicitud inválida."` y el `correlationId` de la solicitud

#### Scenario: Expired access token
- **WHEN** un servicio recibe una solicitud protegida en la que el token enviado mediante `Authorization` está vencido
- **THEN** rechaza la solicitud como no autenticada

### Requirement: Role-based access and user role management
El sistema MUST permitir que los roles `CLIENTE` y `EVENT_OWNER` coexistan en una cuenta. Solo un Administrador puede asignar o revocar `EVENT_OWNER` a un cliente registrado; `ADMINISTRADOR` no puede asignarse desde la gestión habitual de usuarios.

#### Scenario: Administrator grants event owner role
- **WHEN** un Administrador asigna `EVENT_OWNER` a un cliente registrado
- **THEN** el usuario conserva `CLIENTE` y obtiene también `EVENT_OWNER`

#### Scenario: Non-administrator changes roles
- **WHEN** un usuario que no tiene `ADMINISTRADOR` intenta asignar o revocar `EVENT_OWNER`
- **THEN** Identidad responde `403` con `code: "FORBIDDEN"`, `message: "Permisos insuficientes."` y el `correlationId` de la solicitud

#### Scenario: Role management without valid authentication
- **WHEN** una persona intenta asignar o revocar `EVENT_OWNER` sin JWT o con un JWT inválido
- **THEN** Identidad responde `401` con `code: "UNAUTHORIZED"`, `message: "Credenciales inválidas o ausentes."` y el `correlationId` de la solicitud

#### Scenario: Client search with invalid request
- **WHEN** un Administrador consulta clientes sin correo o con un correo inválido
- **THEN** Identidad responde `400` con `code: "INVALID_REQUEST"`, `message: "Solicitud inválida."` y el `correlationId` de la solicitud

#### Scenario: Client search without valid authentication
- **WHEN** una persona consulta clientes sin JWT o con un JWT inválido
- **THEN** Identidad responde `401` con `code: "UNAUTHORIZED"`, `message: "Credenciales inválidas o ausentes."` y el `correlationId` de la solicitud

#### Scenario: Client search by a non-administrator
- **WHEN** una persona autenticada que no tiene `ADMINISTRADOR` consulta clientes
- **THEN** Identidad responde `403` con `code: "FORBIDDEN"`, `message: "Permisos insuficientes."` y el `correlationId` de la solicitud

#### Scenario: Role change and existing token
- **WHEN** un rol de un usuario se agrega o revoca mientras este conserva un JWT ya emitido
- **THEN** los servicios continúan validando los claims del token hasta su vencimiento y el cambio aplica en el siguiente inicio de sesión

### Requirement: Initial administrator provisioning
El sistema MUST crear una cuenta inicial `ADMINISTRADOR` desde configuración del entorno solo cuando no exista ya un Administrador. El aprovisionamiento MUST ser idempotente y nunca sobrescribir una cuenta existente.

#### Scenario: No administrator exists and configuration is present
- **WHEN** Identidad inicia y no existe un Administrador, con la configuración de aprovisionamiento requerida
- **THEN** crea una cuenta Administrador usando esa configuración

#### Scenario: Administrator already exists
- **WHEN** Identidad inicia y ya existe un Administrador
- **THEN** no crea ni sobrescribe cuentas, roles o credenciales existentes

#### Scenario: Missing bootstrap configuration
- **WHEN** Identidad inicia sin Administrador y falta la configuración requerida
- **THEN** el servicio falla con un error claro y no crea credenciales predeterminadas
