# Spec Delta

## Purpose

Define el registro, autenticación y administración de roles que habilita el acceso autorizado a los servicios del MVP.

## ADDED Requirements

### Requirement: Registro público de Clientes

El sistema SHALL permitir el registro público de una cuenta mediante `POST /api/v1/auth/register`, asignando exclusivamente el rol `CLIENTE`. El correo electrónico SHALL normalizarse antes de buscarlo o almacenarlo, y su valor normalizado SHALL ser único. La respuesta exitosa SHALL devolver la identidad creada sin incluir credenciales sensibles.

#### Scenario: Registro exitoso
- **WHEN** se recibe una solicitud con correo y contraseña que cumplen las reglas contractuales y el correo normalizado no está registrado
- **THEN** el sistema crea la cuenta con el rol `CLIENTE` y responde `201 Created` con `userId`, el correo normalizado y `roles`, sin incluir la contraseña ni su hash.

#### Scenario: Normalización del correo
- **WHEN** se recibe un correo con espacios al principio o al final, o con letras mayúsculas
- **THEN** el sistema quita los espacios externos y convierte el correo a minúsculas antes de buscarlo y almacenarlo.

#### Scenario: Sin verificación del dominio
- **WHEN** se recibe un correo que cumple las reglas sintácticas establecidas
- **THEN** el sistema no verifica la existencia del dominio ni requiere confirmación por correo electrónico para completar el registro.

#### Scenario: Correo inválido
- **WHEN** el correo no tiene una única `@`, tiene vacía la parte local o de dominio, contiene espacios internos o supera los 254 caracteres
- **THEN** el sistema rechaza el registro con `400 INVALID_REQUEST`.

#### Scenario: Contraseña inválida
- **WHEN** la contraseña tiene menos de 8 caracteres o supera los 72 bytes en UTF-8
- **THEN** el sistema rechaza el registro con `400 INVALID_REQUEST`.

#### Scenario: Contraseña sin normalización
- **WHEN** se recibe una contraseña que cumple las reglas de longitud
- **THEN** el sistema utiliza exactamente el valor recibido, sin quitar espacios ni aplicar normalizaciones, y no exige mayúsculas, números ni símbolos.

#### Scenario: Correo normalizado ya registrado
- **WHEN** el correo normalizado coincide con el de una cuenta existente
- **THEN** el sistema rechaza el registro con `409 EMAIL_ALREADY_REGISTERED` y el mensaje `Ya existe una cuenta registrada con ese correo electrónico.`.

#### Scenario: Error de validación
- **WHEN** los datos recibidos están ausentes o no cumplen las reglas contractuales
- **THEN** el sistema responde `400 INVALID_REQUEST` utilizando la estructura de error con `code`, `message` y `correlationId` de la solicitud actual.

### Requirement: Emisión de JWT

El sistema SHALL permitir la autenticación pública mediante `POST /api/v1/auth/login`. Ante credenciales válidas, SHALL emitir un JWT firmado con RS256 que contenga los claims `sub` (ID del usuario), `roles` y `exp` (vencimiento a treinta minutos). El token SHALL incluir los roles vigentes de la cuenta al momento del login.

#### Scenario: Login exitoso
- **WHEN** se recibe una solicitud con correo y contraseña válidos que corresponden a una cuenta existente
- **THEN** el sistema responde `200 OK` con `accessToken`, `tokenType` igual a `Bearer` y `expiresIn` igual a `1800` segundos.

#### Scenario: Normalización del correo durante el login
- **WHEN** se recibe un correo con espacios externos o letras mayúsculas
- **THEN** el sistema quita los espacios externos y convierte el correo a minúsculas antes de buscar la cuenta.

#### Scenario: Validación de contraseña durante el login
- **WHEN** se recibe una contraseña
- **THEN** el sistema utiliza exactamente el valor recibido, sin recortarlo ni normalizarlo, admite como máximo 72 bytes en UTF-8 y no aplica el mínimo de 8 caracteres exigido para el registro.

#### Scenario: Contraseña vacía o demasiado extensa
- **WHEN** la contraseña está vacía o supera los 72 bytes en UTF-8
- **THEN** el sistema rechaza la solicitud con `400 INVALID_REQUEST`.

#### Scenario: Correo inválido o datos ausentes
- **WHEN** falta algún dato obligatorio o el correo no cumple las reglas sintácticas contractuales
- **THEN** el sistema rechaza la solicitud con `400 INVALID_REQUEST`.

#### Scenario: Credenciales incorrectas
- **WHEN** el correo normalizado no corresponde a una cuenta existente o la contraseña es incorrecta
- **THEN** el sistema responde `401 INVALID_CREDENTIALS` con el mensaje `Correo electrónico o contraseña inválidos.`, sin distinguir cuál de las dos condiciones ocurrió.

#### Scenario: Emisión de claims y roles vigentes
- **WHEN** el sistema emite un JWT para una cuenta autenticada
- **THEN** el token incluye `sub` con el ID del usuario, `roles` como array de cadenas únicas y `exp` con vencimiento a treinta minutos. El orden de los roles no tiene significado y se comparan como conjunto.

#### Scenario: Respuesta sin credenciales inválidas
- **WHEN** la autenticación falla por datos inválidos o credenciales incorrectas
- **THEN** el sistema no emite ni devuelve un JWT.

Los errores de login SHALL utilizar la estructura `code`, `message` y `correlationId` correspondiente a la solicitud actual.

### Requirement: Administración del rol EVENT_OWNER

El sistema SHALL permitir asignar y revocar el rol `EVENT_OWNER` exclusivamente a usuarios que tengan el rol `CLIENTE`. Ambas operaciones SHALL requerir autenticación mediante JWT con rol `ADMINISTRADOR`, conservar el rol `CLIENTE` y ser idempotentes. La asignación y revocación SHALL reflejarse en los JWT emitidos en el siguiente login, sin modificar los tokens ya emitidos, cuyos claims permanecen vigentes hasta su vencimiento.

#### Scenario: Asignación de EVENT_OWNER
- **WHEN** un administrador autenticado ejecuta `PUT /api/v1/users/{userId}/roles/EVENT_OWNER` sobre un usuario con rol `CLIENTE`
- **THEN** el sistema asigna `EVENT_OWNER` y responde `200` con `userId` y los roles resultantes, incluyendo `CLIENTE` y `EVENT_OWNER`.

#### Scenario: Revocación de EVENT_OWNER
- **WHEN** un administrador autenticado ejecuta `DELETE /api/v1/users/{userId}/roles/EVENT_OWNER` sobre un usuario con rol `CLIENTE` y `EVENT_OWNER`
- **THEN** el sistema revoca `EVENT_OWNER` y responde `200` con `userId` y los roles resultantes, conservando `CLIENTE`.

#### Scenario: Operación idempotente
- **WHEN** un administrador repite una asignación o revocación que ya se encuentra aplicada
- **THEN** el sistema responde `200` con los roles resultantes, sin producir cambios adicionales.

#### Scenario: Autenticación y autorización
- **WHEN** se solicita una asignación o revocación con un JWT ausente o inválido, o con un usuario autenticado que no posee rol `ADMINISTRADOR`
- **THEN** el sistema responde respectivamente `401 UNAUTHORIZED` con el mensaje `Credenciales inválidas o ausentes.` o `403 FORBIDDEN` con el mensaje `Permisos insuficientes.`.

#### Scenario: Usuario destinatario inexistente o sin rol CLIENTE
- **WHEN** se intenta asignar o revocar `EVENT_OWNER` sobre un usuario inexistente o que no posee el rol `CLIENTE`
- **THEN** el sistema responde `404 USER_NOT_FOUND` con el mensaje `Cliente no encontrado.`, sin revelar información de otras cuentas.

#### Scenario: Solicitud inválida
- **WHEN** la solicitud o alguno de sus parámetros es inválido
- **THEN** el sistema responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.`.

#### Scenario: Intento de asignar o revocar ADMINISTRADOR
- **WHEN** se intenta utilizar `PUT` o `DELETE` sobre `/api/v1/users/{userId}/roles/ADMINISTRADOR`
- **THEN** el sistema responde `404 NOT_FOUND`, sin modificar cuentas ni roles.

#### Scenario: Vigencia de los JWT existentes
- **WHEN** se asigna o revoca `EVENT_OWNER` a un usuario que ya tiene JWT emitidos
- **THEN** los nuevos JWT reflejan los roles vigentes al iniciar sesión nuevamente, mientras que los tokens ya emitidos conservan sus claims originales hasta vencer.

Todos los errores SHALL utilizar la estructura `code`, `message` y `correlationId` de la solicitud actual.

### Requirement: Búsqueda administrativa de clientes

El sistema SHALL permitir a un usuario autenticado con rol `ADMINISTRADOR` consultar clientes mediante `GET /api/v1/users?email={email}`. Identidad SHALL normalizar el correo recibido quitando los espacios externos y convirtiéndolo a minúsculas antes de realizar la búsqueda. La búsqueda SHALL realizar una coincidencia exacta del correo normalizado exclusivamente entre cuentas con rol `CLIENTE`. No SHALL permitir búsquedas parciales ni listados de usuarios. La respuesta SHALL excluir contraseñas y hashes.

#### Scenario: Consulta exacta válida
- **WHEN** un administrador autenticado envía `GET /api/v1/users?email={email}` con un correo coincidente con una cuenta `CLIENTE`
- **THEN** responde `200` con los datos básicos del cliente, sin contraseñas ni hashes.

#### Scenario: Normalización del correo en la búsqueda

- **WHEN** un administrador autenticado realiza una búsqueda utilizando un correo con espacios externos o letras mayúsculas
- **THEN** Identidad normaliza el correo antes de buscar y devuelve la cuenta correspondiente al correo normalizado, si existe.

#### Scenario: Correo ausente o inválido

- **WHEN** un administrador autenticado solicita la búsqueda sin proporcionar un correo o proporcionando uno inválido
- **THEN** Identidad responde `400 INVALID_REQUEST` con el mensaje `Solicitud inválida.`
- **AND** utiliza la estructura de error `code`, `message` y `correlationId` de la solicitud actual.

#### Scenario: Autenticación ausente o inválida

- **WHEN** se solicita la búsqueda sin un JWT o con un JWT inválido
- **THEN** Identidad responde `401 UNAUTHORIZED` con el mensaje `Credenciales inválidas o ausentes.`
- **AND** utiliza la estructura de error `code`, `message` y `correlationId` de la solicitud actual.

#### Scenario: Protección del correo consultado en Bitácora

- **WHEN** un administrador realiza una búsqueda de clientes por correo electrónico
- **THEN** Identidad no registra el correo utilizado como parámetro de búsqueda en Bitácora.

#### Scenario: Rol insuficiente para la búsqueda

- **WHEN** un usuario autenticado sin el rol `ADMINISTRADOR` solicita la búsqueda
- **THEN** Identidad responde `403 FORBIDDEN` con el mensaje `Permisos insuficientes.`
- **AND** utiliza la estructura de error `code`, `message` y `correlationId` de la solicitud actual.

#### Scenario: Cliente no encontrado

- **WHEN** un administrador autenticado busca un correo válido y normalizado que no corresponde a ninguna cuenta con rol `CLIENTE`
- **THEN** Identidad responde `404 USER_NOT_FOUND` con el mensaje `Cliente no encontrado.`
- **AND** utiliza la estructura de error `code`, `message` y `correlationId` de la solicitud actual
- **AND** no revela información de otras cuentas.

#### Scenario: Intento de listado o búsqueda parcial
- **WHEN** se intenta listar cuentas o realizar una búsqueda parcial
- **THEN** el sistema rechaza la solicitud.

### Requirement: Aprovisionamiento del Administrador inicial

El sistema SHALL aprovisionar automáticamente un Administrador inicial durante el inicio del microservicio Identidad, utilizando las variables de entorno `INITIAL_ADMIN_EMAIL` e `INITIAL_ADMIN_PASSWORD`. El proceso SHALL ser idempotente, no SHALL sobrescribir cuentas existentes y no SHALL exponer un endpoint específico para esta operación.

#### Scenario: Aprovisionamiento inicial
- **WHEN** se inicia Identidad y no existe ningún usuario con rol `ADMINISTRADOR`, y ambas variables de entorno están configuradas con valores válidos
- **THEN** el sistema crea la cuenta con un `userId` generado por Identidad y exclusivamente el rol `ADMINISTRADOR`.

#### Scenario: Administrador ya existente
- **WHEN** se inicia Identidad y ya existe un usuario con rol `ADMINISTRADOR`
- **THEN** el sistema omite el aprovisionamiento y no modifica ni sobrescribe ninguna cuenta existente.

#### Scenario: El correo configurado pertenece a una cuenta existente sin rol ADMINISTRADOR

- **GIVEN** no existe ningún usuario con rol `ADMINISTRADOR`
- **AND** `INITIAL_ADMIN_EMAIL` corresponde a una cuenta existente que no tiene ese rol
- **WHEN** se ejecuta el aprovisionamiento inicial
- **THEN** Identidad no modifica la cuenta existente ni le asigna el rol `ADMINISTRADOR`
- **AND** informa claramente el conflicto de configuración
- **AND** no completa el inicio del microservicio.

#### Scenario: Configuración requerida ausente o inválida
- **WHEN** se inicia Identidad, no existe ningún Administrador y falta alguna variable de entorno o sus valores no son válidos
- **THEN** el aprovisionamiento falla, Identidad no inicia y comunica claramente el motivo.

#### Scenario: Ejecución repetida
- **WHEN** se ejecuta nuevamente el proceso de aprovisionamiento después de haber creado el Administrador inicial
- **THEN** el sistema reconoce que ya existe un Administrador y no crea duplicados ni modifica cuentas existentes.
