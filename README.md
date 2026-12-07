# Ticketera Virtual — Etapa I: Core

## Descripción

Desarrollo del núcleo funcional de la Ticketera Virtual, que comprende backend, APIs, autenticación, gestión de eventos, compra de tickets y mockups de los principales flujos.

## Microservicios

| Microservicio | Responsabilidad | Puerto |
|---|---|---|
| Identidad y acceso | Registro, autenticación, emisión de JWT y administración de permisos. | 8001 |
| Gestión de eventos | Creación, edición, consulta, publicación y despublicación de eventos. | 8002 |
| Inventario y compras | Inicialización de inventario, consulta de disponibilidad y procesamiento de compras. | 8003 |
| Bitácora y auditoría | Registro, replicación y consulta administrativa de eventos de auditoría. | 8004 |

## Preparación del entorno de integración

Requiere Docker Compose, Java 21, Maven y OpenSSL. Compose administra
únicamente PostgreSQL y RabbitMQ; los servicios Java se ejecutan directamente
en Fedora. **La preparación desde cero y la repetición del flujo completo
todavía no se verificaron.**

### Infraestructura y configuración

1. Partir de `.env.example` para configurar `POSTGRES_USER`,
   `POSTGRES_PASSWORD`, `RABBITMQ_USERNAME` y `RABBITMQ_PASSWORD` en un `.env`
   local. Son credenciales de prueba; no incorporarlas al repositorio.
2. Ejecutar `docker compose up -d` y verificar `docker compose ps`.
   PostgreSQL escucha en 5432 y RabbitMQ en 5672; su consola está en 15672.
   `init-databases.sql` crea las cuatro bases solo al inicializar un volumen
   PostgreSQL nuevo; no vuelve a ejecutarse sobre uno existente.
3. Configurar en el entorno de los procesos Java `DB_USERNAME`, `DB_PASSWORD`,
   `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`, `JWT_PUBLIC_KEY` y
   `SERVICE_TOKEN`; para Identidad también `JWT_PRIVATE_KEY`,
   `INITIAL_ADMIN_EMAIL` e `INITIAL_ADMIN_PASSWORD`. Las credenciales de BD
   y RabbitMQ deben coincidir con las que usa la infraestructura existente.
   `INITIAL_ADMIN_EMAIL` y `INITIAL_ADMIN_PASSWORD` se leen como variables de
   entorno al aprovisionar una base de Identidad sin administrador.
4. El par RSA de prueba debe ser de al menos 2048 bits; Identidad necesita la
   privada en PEM PKCS#8 y todos los servicios la pública correspondiente.
   Para generar un par nuevo sin sobrescribir archivos existentes:

   ```bash
   if test -e private_key_pkcs8.pem || test -e public_key.pem; then
     echo "Ya hay claves: no se sobrescribieron"
   else
     umask 077
     openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out private_key_pkcs8.pem &&
       openssl pkey -in private_key_pkcs8.pem -pubout -out public_key.pem
   fi
   ```

   Para usar un par existente, exportar su contenido desde archivos protegidos
   en cada terminal, sin publicar las claves:

   ```bash
   export JWT_PRIVATE_KEY="$(cat private_key_pkcs8.pem)"
   export JWT_PUBLIC_KEY="$(cat public_key.pem)"
   ```

   Los `application-local.yml` existentes son locales e ignorados por Git:
   contienen credenciales y pueden introducir valores incompatibles; no se
   necesitan si se configura el entorno explícitamente. No usar los scripts
   auxiliares generados en pruebas anteriores como guía de verificación.
5. Si se usan los puertos 8001–8004, configurar además
   `MS_EVENTOS_URL=http://localhost:8002` en Ventas. Los puertos por defecto de
   los archivos `application.yml` son 8081–8084.

### Compilación e inicio

No hay un POM agregador en la raíz. Desde la raíz:

```bash
for servicio in ms-identidad ms-eventos ms-ventas ms-bitacora; do
  mvn -f "$servicio/pom.xml" package -DskipTests || break
done
```

En terminales separadas, con las variables correspondientes configuradas:

```bash
java -Dserver.port=8001 -jar ms-identidad/target/ms-identidad-1.0.0.jar
java -Dserver.port=8002 -jar ms-eventos/target/ms-eventos-1.0.0.jar
java -Dserver.port=8003 -jar ms-ventas/target/ms-ventas-1.0.0.jar
java -Dserver.port=8004 -jar ms-bitacora/target/ms-bitacora-1.0.0.jar
```

Flyway se ejecuta al iniciar cada servicio contra su base. Consultar
`flyway_schema_history` en cada base para confirmar versiones y éxito. La
configuración actual conecta por defecto con el mismo usuario PostgreSQL;
usar bases separadas no demuestra aislamiento de permisos entre servicios.

### Restablecimiento

No se ejecutó ni validó un restablecimiento a estado inicial. Detener o
reiniciar procesos y contenedores sin borrar volúmenes conserva los datos y
no produce un estado inicial. Borrar volúmenes o bases destruiría datos
existentes y requiere autorización previa; no ejecutar `docker compose down -v`
como parte de esta guía.

## Estado de la integración (Tarea 5.1)

Observaciones del 5 de diciembre de 2026 sobre el entorno existente, no
garantías para una instalación nueva:

- Compose mostró PostgreSQL y RabbitMQ saludables; cuatro procesos Java
  escuchaban en 8001–8004. Los intentos anónimos de `/actuator/health`
  devolvieron 403, 404, 401 y 401 respectivamente: no son pruebas de salud.
- Flyway registró versiones exitosas 1–2 en Identidad y Eventos, 1–4 en Ventas
  y 1–3 en Bitácora. La verificación de permisos exclusivos sigue pendiente.
- Se observaron bindings de inicialización y respuesta de inventario, DLQ y
  auditoría. La conformidad integral de la topología y su comportamiento bajo
  fallos no se verificaron.
- `POST /api/v1/auth/login` con el propietario devolvió 200. En Bitácora se
  observaron `INICIADA` y `CIERRE` del login de Identidad con el mismo
  `correlationId` y estado 200. Esto no demuestra auditoría de todo el flujo.
- `POST /api/v1/events` con los campos obligatorios, un participante y una zona
  devolvió 201 (`evt-ac7d4b36`). El detalle devolvió 200 pero listas vacías;
  PostgreSQL confirmó el evento y el participante individual, **sin asociación
  al evento ni zona persistida**. El 400 anterior no probaba una falla de
  deserialización: al menos una solicitud omitía campos obligatorios.

**Corrección local de Eventos (5 de diciembre):** asociaciones, zonas y
asientos se guardan y recuperan mediante repositorios, sin relaciones JPA
entre `Event.id` y `event_id`. Una prueba transaccional sobre PostgreSQL
verificó creación, consulta, edición repetida, aislamiento de otro evento y
el contenido del comando de inicialización en outbox. La prueba revierte sus
datos al terminar; no acredita el envío por RabbitMQ ni la recepción en Ventas.
El arranque de la instancia modificada y las solicitudes HTTP contra ella no
quedaron verificados: el depurador indicó que se adjuntó, pero la instancia no
escuchó en el puerto alternativo y dejó de aparecer como sesión activa.

Para repetir la prueba de persistencia, con PostgreSQL accesible, esquema de
Eventos ya migrado y credenciales `DB_USERNAME`/`DB_PASSWORD` configuradas:

```bash
TICKETERA_EVENTOS_DB_TESTS=true mvn -f ms-eventos/pom.xml -Dtest=EventOfferPersistenceTest test
```

Quedan pendientes la publicación e inicialización de inventario, disponibilidad
y compra, la auditoría correlacionada integral y el restablecimiento y
repetición desde un estado conocido. Las tareas 4.1 y 4.2 cubren Identidad y
Bitácora; la emisión HTTP de Eventos y Ventas permanece pendiente según la nota
del change. La tarea 5.1 sigue sin marcar.

## Organizacióndelequipo

| Área | Tareas | Responsable |
|---|---|---|
| Identidad y acceso | 1.1 a 1.4 | Cristian |
| Gestión de eventos | 2.1 a 2.4 | Gustavo |
| Inventario y compras | 3.1 a 3.5 | Gustavo |
| Bitácora y auditoría | 4.1 a 4.4 | Cristian |
| Integración del sistema | 5.1 a 5.3 | Gustavo |

## Documentación del proyecto

Los artefactos y acuerdos técnicos se encuentran organizados en:

- `openspec/ADRs.md`: decisiones técnicas aprobadas.
- `openspec/changes/etapa-i-ticketera-core/proposal.md`: alcance y objetivos de la etapa.
- `openspec/changes/etapa-i-ticketera-core/design.md`: diseño técnico.
- `openspec/changes/etapa-i-ticketera-core/specs/`: especificaciones funcionales.
- `openspec/changes/etapa-i-ticketera-core/tasks.md`: tareas de implementación.
- `openspec/changes/etapa-i-ticketera-core/contratos-v2.md`: contratos de integración entre servicios.

## Flujo de trabajo

El desarrollo se organiza mediante OpenSpec, en tres etapas incrementales. Cada etapa se gestiona como un *change*, siguiendo el flujo:

**`proposal → specs → design → tasks → implement → archive`**

Las pautas de contribución, ramas, pruebas y CI se documentan en `CONTRIBUTE.md`.

### Flujo de ramas y decisiones

El equipo trabajará con ramas de funcionalidad alineadas a los microservicios o áreas asignadas. Queda a criterio de cada desarrollador trabajar en ramas individuales por microservicio o agrupar sus servicios en una rama de trabajo, integrando siempre los cambios hacia la rama compartida mediante Pull Requests.

Durante la implementación, la comunicación entre servicios se regirá por los contratos definidos en `contratos-v2.md`, mientras que las decisiones técnicas y los parches de diseño se regirán por `openspec/ADRs.md`. Cualquier modificación de estos contratos o decisiones requerirá revisión y acuerdo previo entre los desarrolladores antes de su integración.

## Entregables

- `CONTRIBUTE.md` con el flujo de trabajo del equipo.
- Changes de OpenSpec archivados con sus especificaciones, diseño y tareas.
- Mockups de los flujos principales.
- APIs funcionales.
- Pruebas de unidad e integración.
- Datos iniciales variados.
- Entorno reproducible para desarrollo y evaluación.
- Bitácora de documentación del proyecto.
