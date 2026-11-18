# Spec Delta

## Purpose

Define cómo las personas se registran y autentican, cómo se aplican los roles de la plataforma y cómo se crea de forma segura la cuenta inicial de administración.

## ADDED Requirements

### Requirement: Client registration
El sistema MUST permitir el registro autónomo de clientes con una dirección de correo única normalizada y una contraseña. Cada cuenta nueva MUST recibir el rol `CLIENTE` y no debe recibir otros roles por el contenido del request.

#### Scenario: Successful client registration
- **WHEN** una persona envía datos válidos de registro con un correo no utilizado
- **THEN** el sistema crea una cuenta con rol `CLIENTE` y devuelve la identidad creada sin credenciales sensibles

#### Scenario: Email already registered
- **WHEN** una persona intenta registrarse con un correo que ya está registrado, ignorando diferencias de mayúsculas o espacios normalizados
- **THEN** el sistema rechaza el registro y no crea otra cuenta

### Requirement: Stateless access tokens
El sistema MUST autenticar credenciales válidas mediante JWT de acceso stateless con roles y vencimiento de 30 minutos. Los servicios MUST poder validar el token localmente sin consultar Identidad en cada solicitud.

#### Scenario: Successful login
- **WHEN** un usuario presenta credenciales válidas
- **THEN** Identidad devuelve un JWT de acceso que contiene los roles vigentes y vence en 30 minutos

#### Scenario: Invalid credentials
- **WHEN** un usuario presenta credenciales incorrectas
- **THEN** el sistema rechaza la autenticación y no emite un token

#### Scenario: Expired access token
- **WHEN** un servicio recibe un JWT vencido
- **THEN** rechaza la solicitud como no autenticada

### Requirement: Role-based access and user role management
El sistema MUST permitir que los roles `CLIENTE` y `EVENT_OWNER` coexistan en una cuenta. Solo un Administrador puede asignar o revocar `EVENT_OWNER` a un cliente registrado; `ADMINISTRADOR` no puede asignarse desde la gestión habitual de usuarios.

#### Scenario: Administrator grants event owner role
- **WHEN** un Administrador asigna `EVENT_OWNER` a un cliente registrado
- **THEN** el usuario conserva `CLIENTE` y obtiene también `EVENT_OWNER`

#### Scenario: Non-administrator changes roles
- **WHEN** un usuario que no tiene `ADMINISTRADOR` intenta asignar o revocar `EVENT_OWNER`
- **THEN** el sistema rechaza la operación por permisos insuficientes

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
