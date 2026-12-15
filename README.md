
# Ticketera Virtual — Etapas I y II

## Integrantes

| Nombre | Email |
|--------|-------|
| Gustavo Reyes | gustavo.reyes@protonmail.com |
| Cristian Gunther | cristianwalter@gmail.com |

## Descripción

Backend de una ticketera virtual para gestionar usuarios, eventos, inventario, compras y auditoría, con un servicio independiente de recomendaciones personalizadas incorporado en la Etapa II.
Este README resume la arquitectura, las funcionalidades implementadas y los recursos del proyecto.

## Documentación y recursos

| Documentación / Recurso | Contenido |
|---|---|
| [docs/openapi/](docs/openapi/) | OpenAPI 3.0.3 de [Identidad](docs/openapi/identidad.yaml), [Eventos](docs/openapi/eventos.yaml), [Ventas](docs/openapi/ventas.yaml) y [Bitácora](docs/openapi/bitacora.yaml). |
| [arquitectura-ticketera.mmd](arquitectura-ticketera.mmd) | Diagrama de arquitectura general de la Ticketera: microservicios, persistencia y comunicación entre componentes. |
| [docs/mockups/](docs/mockups/) | Prototipo estático y navegable para visualizar recorridos, pantallas y permisos. No llama al backend ni ejecuta operaciones. |
| [scripts/](scripts/) | `servicios-docentes.sh` inicia, detiene y consulta el estado de los microservicios. |
| [openspec/specs/](openspec/specs/) | Especificaciones vigentes de las capacidades del sistema. |
| [openspec/acuerdos-implementacion.md](openspec/acuerdos-implementacion.md) | Decisiones y parches de MVP aprobados. |
| [Change archivado de Etapa I](openspec/changes/archive/2026-12-12-etapa-i-ticketera-core/) | Propuesta, diseño, tareas y registro de la etapa completada. |
| [Change archivado de Etapa II](openspec/changes/archive/2026-12-15-etapa-ii-ticketera/) | Propuesta, diseño, tareas, contratos y especificaciones de la etapa. |
| [SSOT de Etapa II](openspec/ssot-etapa-ii.md) | Fuente única de verdad para el alcance y los acuerdos de la Etapa II. |
| [contratos-v2.md](openspec/changes/archive/2026-12-12-etapa-i-ticketera-core/contratos-v2.md) | Contrato de mensajes e integraciones entre servicios. |
| [fuentes/DEUDA-TECNICA.md](fuentes/DEUDA-TECNICA.md) | Limitaciones conocidas y aspectos pendientes de evolución. |
| [fuentes/ADR.md](fuentes/ADR.md) | Registro de decisiones arquitectónicas (ADR) del proyecto: arquitectura de microservicios, persistencia, mensajería, autenticación y diseño del recomendador. |
| [fuentes/EXPLORACION-ETAPA-I.md](fuentes/EXPLORACION-ETAPA-I.md) | Exploración inicial del MVP: criterios, decisiones y contratos de alto nivel que antecedieron al diseño y la implementación. Documento histórico, no normativo. |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Pautas de contribución del repositorio. |
| [DATOS-PARA-PRUEBAS.md](DATOS-PARA-PRUEBAS.md) | Datos y escenarios de prueba para la evaluación. |
| [database/backup/](database/backup/) | Respaldos PostgreSQL de las cuatro bases de datos, preparados para restaurar el entorno de evaluación. |

## Proyecto y stack

El MVP evolucionó de cuatro a cinco microservicios Spring Boot entre las Etapas I y II. Los endpoints protegidos validan JWT RS256; RabbitMQ transporta flujos asíncronos entre servicios y PostgreSQL mantiene datos separados por dominio. En la Etapa II se incorporó un servicio opcional de recomendaciones, que consulta por HTTP el historial de compras y el catálogo de eventos.

| Tecnología | Uso comprobado |
|---|---|
| Java 21 y Spring Boot 3.5.7 | Implementación de los cuatro servicios. |
| Spring Web, Security y Data JPA | APIs HTTP, autorización y persistencia. |
| PostgreSQL 16 y Flyway | Bases de datos y migraciones de esquema. |
| RabbitMQ 3 | Publicación de eventos de dominio y replicación de auditoría. |
| Docker Compose | Levanta PostgreSQL y RabbitMQ para desarrollo local. |
| Maven | Cada microservicio tiene su propio `pom.xml`; no hay POM raíz ni Maven Wrapper. |

Los mockups son HTML estático; no constituyen un frontend conectado.

## Arquitectura y estructura

Cada microservicio conserva su propia base de datos. No comparten tablas: se coordinan por
RabbitMQ y por llamadas HTTP internas puntuales, de acuerdo con los contratos disponibles.

| Servicio | Puerto | Responsabilidad |
|---|---:|---|
| `ms-identidad` | 8081 | Registro de clientes, login, emisión de JWT y administración de clientes y del rol `EVENT_OWNER`. |
| `ms-eventos` | 8082 | Eventos, visibilidad, publicación, estado y despublicación. |
| `ms-ventas` | 8083 | Inicialización de inventario, disponibilidad, cierre de ventas y compras. |
| `ms-bitacora` | 8084 | Recepción, persistencia y consulta administrativa de auditoría. |
| `ms-recomendaciones` | 8085 | Recomendaciones de eventos para clientes autenticados, a partir del historial de compras y del catálogo público. |

PostgreSQL y RabbitMQ escuchan, respectivamente, en los puertos 5432 y 5672. Compose
también publica la consola de administración de RabbitMQ en 15672.

### Distribución de responsabilidades de implementación

La Etapa I fue desarrollada por ambos integrantes, con responsabilidades de implementación distribuidas por microservicio e integración del MVP.
La siguiente tabla identifica al responsable de implementación de cada microservicio y las tareas de OpenSpec realizadas por cada integrante. Las tareas transversales se identifican por separado.

#### Etapa I

| Microservicio / ámbito       | Responsable de implementación | Tareas                  |
| ---------------------------- | ----------------------------- | ----------------------- |
| Estructura base de servicios | Gustavo                       | 0.1, 0.2, 0.3           |
| Identidad y acceso           | Cristian                      | 1.1, 1.2, 1.3, 1.4      |
| Gestión de eventos           | Gustavo                       | 2.1, 2.2, 2.3, 2.4      |
| Inventario y compras         | Gustavo                       | 3.1, 3.2, 3.3, 3.4, 3.5 |
| Bitácora y auditoría         | Cristian                      | 4.1, 4.2, 4.3, 4.4      |
| Integración del MVP          | Gustavo                       | 5.1, 5.2, 5.3           |

#### Etapa II — versión publicada en `main`

La Etapa II documentada a continuación corresponde a la versión implementada individualmente por Gustavo y publicada en la rama main. Incorpora el servicio de recomendaciones y sus integraciones con los microservicios existentes. Esta versión no incluye la implementación alternativa de caché del catálogo.

| Microservicio / ámbito | Responsable de implementación | Tareas |
|---|---|---|
| `ms-ventas`: historial de eventos adquiridos | Gustavo | 1.1, 1.2 |
| `ms-eventos`: endpoint interno de resolución de categorías y ajustes del catálogo | Gustavo | 2.1, 2.2 |
| `ms-recomendaciones`: servicio, seguridad, integraciones y selección | Gustavo | 3.1 a 3.8 |
| Integración local y documentación | Gustavo | 4.1, 4.2, 4.3 |




### Estructura del repositorio

```text
.
├── .agents/             # Skills de OpenSpec
├── database/backup/     # Respaldos de las cuatro bases PostgreSQL
├── docs/
│   ├── openapi/          # Especificaciones HTTP por servicio
│   └── mockups/          # Prototipo HTML estático
├── fuentes/             # Enunciado, deuda técnica y exploración
├── ms-bitacora/
├── ms-eventos/
├── ms-identidad/
├── ms-recomendaciones/
├── ms-ventas/
├── openspec/
│   ├── changes/archive/ # Changes archivados de Etapas I y II
│   ├── specs/           # Especificaciones vigentes
│   └── ssot-etapa-ii.md
├── scripts/             # Lanzador de los servicios
├── testing/             # Scripts y datos auxiliares de pruebas
├── docker-compose.yml
├── init-databases.sql
├── CONTRIBUTING.md
└── README.md
```

### Comunicación entre servicios

- Al publicar un evento, Eventos envía por RabbitMQ los comandos para inicializar y activar
  el inventario de Ventas; Ventas devuelve los resultados y Eventos actualiza el estado.
- Ventas consulta a Eventos por HTTP para verificar la existencia de un evento cuando lo
  necesita. Son integraciones internas, no pantallas ni APIs de consumidor final.
- Identidad y Bitácora publican eventos de auditoría mediante RabbitMQ; Bitácora los
  persiste y ofrece su consulta administrativa. La emisión HTTP instrumentada actualmente
  está en esos dos servicios; no se debe asumir cobertura uniforme de Eventos y Ventas.

## Funcionalidades implementadas

### Etapa I

- **Identidad:** registro público como `CLIENTE`, autenticación y emisión de JWT. Un
  administrador puede buscar clientes por correo y asignar o revocar `EVENT_OWNER`.
- **Eventos:** creación y edición permitida de eventos, consulta pública y ampliada,
  publicación asíncrona, consulta de estado y despublicación. La edición general exige
  propiedad; el administrador puede modificar la descripción mediante la operación
  específica y gestionar publicaciones.
- **Inventario y ventas:** disponibilidad para localidades numeradas y zonas por cantidad,
  control de inventario y compra idempotente de entradas.
- **Auditoría:** registro y replicación de eventos HTTP `INICIADA` y `CIERRE`, persistencia
  central y búsqueda administrativa paginada.
- **Pago:** Ventas usa un emulador para aprobar o rechazar el resultado de la compra. No
  existe integración con una pasarela de pagos real ni se solicitan datos de tarjeta.

### Etapa II — recomendaciones (incluida en `main`)

- **Historial de compras (`ms-ventas`):** nuevo endpoint interno `GET /api/v1/internal/clients/{clientId}/purchased-events`. Devuelve identificadores únicos de eventos adquiridos, ordenados por la compra más reciente. La consulta usa proyección de datos y paginación, sin cargar las compras completas ni sus tickets. El parámetro `maxEvents` es opcional, tiene valor predeterminado `5` y admite valores de `1` a `20`. La ruta se protege exclusivamente mediante `X-Service-Token`.
- **Resolución de categorías históricas (`ms-eventos`):** nuevo endpoint interno `POST /api/v1/internal/events/categories`. Recibe entre 1 y 20 identificadores de eventos y devuelve las categorías que puede resolver, incluyendo eventos históricos. Se protege exclusivamente mediante `X-Service-Token`.
- **Servicio de recomendaciones (`ms-recomendaciones`):** quinto microservicio independiente, ejecutado en el puerto `8085`. Valida localmente JWT RS256 y permite el acceso únicamente a usuarios con rol `CLIENTE`. El identificador del cliente se obtiene del claim `sub`.
- **Recomendaciones personalizadas:** `GET /api/v1/recommendations` consulta el historial del cliente, resuelve las categorías correspondientes y obtiene los eventos publicados del catálogo público. Asigna una puntuación binaria por coincidencia de categoría, excluye los eventos que aparecen en el historial recibido y prioriza los candidatos con coincidencia. Solo considera eventos cuyo inicio sea posterior al momento de procesamiento de la solicitud.
- **Fallback:** si el historial está vacío o no puede utilizarse, o si la resolución de categorías falla o es incompleta, el servicio devuelve recomendaciones mediante el orden temporal del catálogo, aplicando las exclusiones que correspondan según los datos válidos disponibles. La respuesta informa `source` e `historyAvailable`; una falla del catálogo, en cambio, se comunica como error y no se transforma en fallback.
- **Desacoplamiento:** Recomendaciones se comunica con Ventas y Eventos mediante HTTP y contratos propios. No tiene BD propia, no replica el catálogo ni el historial y no participa del flujo obligatorio de navegación o compra. Su indisponibilidad no bloquea esas operaciones.
- **Límite funcional:** esta entrega no incorpora preferencias declaradas por el usuario, RAG, chatbot ni LLM. La personalización se basa en categorías derivadas del historial de compras.

Los esquemas, rutas y respuestas HTTP están en [docs/openapi/](docs/openapi/). Los mensajes
RabbitMQ se especifican en el contrato de integración disponible.

## Persistencia y bases de datos

Compose crea cuatro bases PostgreSQL independientes:

| Base | Tablas principales según las migraciones |
|---|---|
| `ticketera_identidad` | `users`, `user_roles` y `audit_outbox`. |
| `ticketera_eventos` | `events`, `event_publications`, `participants`, `event_participants`, `event_zones`, `zone_seats` y `outbox`. |
| `ticketera_ventas` | `inventory_configurations`, `inventory_zones`, `numbered_seats`, `initialization_history`, `purchases`, `tickets`, `idempotency_keys` y `outbox`. |
| `ticketera_bitacora` | `audit_logs`, `audit_outbox` y `ack_outbox`. |

Flyway aplica las migraciones desde `src/main/resources/db/migration/` dentro de cada
microservicio. Hibernate valida el esquema al iniciar; no crea ni actualiza tablas.
`init-databases.sql` solo crea las cuatro bases vacías para el contenedor PostgreSQL.

## Ejecución local

### Requisitos

- Java 21 y Maven instalados; no hay Maven Wrapper.
- Docker con el plugin Docker Compose.
- Bash, `curl`, `ps`, `grep` y `ss` o Python 3 para las comprobaciones del lanzador.

### Configuración

Compose levanta únicamente PostgreSQL y RabbitMQ; los microservicios se ejecutan como procesos Java locales. La configuración de aplicación apunta a `localhost` por defecto.

El repositorio incluye el archivo `.env` con las variables necesarias para PostgreSQL, RabbitMQ, JWT, autenticación entre servicios y aprovisionamiento del administrador inicial. No es necesario crear ni copiar otro archivo de configuración.

### Levantar infraestructura y servicios

Desde la raíz del repositorio:

```bash
docker compose up -d
```

En un volumen PostgreSQL nuevo, Compose ejecuta `init-databases.sql` y crea las cuatro bases vacías. Este script solo se ejecuta al inicializar un directorio de datos nuevo; si existe un volumen anterior, hay que comprobar el estado de las bases antes de restaurar.

Restaurá los respaldos antes de iniciar los microservicios:

```bash
for db in ticketera_identidad ticketera_eventos ticketera_ventas ticketera_bitacora; do
  docker exec -i ticketera-postgres pg_restore -U postgres -d "$db" < "database/backup/${db}.dump" || exit 1
done
```

Los archivos están en formato PostgreSQL custom. Cada respaldo contiene el esquema, los datos y el historial de Flyway. No ejecutes la restauración sobre bases que ya contengan datos.

Compilá los cinco microservicios:

```bash
for servicio in ms-identidad ms-eventos ms-ventas ms-bitacora ms-recomendaciones; do
  mvn -f "$servicio/pom.xml" package
done
```

Iniciá los servicios:

```bash
bash scripts/servicios-docentes.sh start
```

El lanzador requiere los JAR `1.0.0` generados en los directorios `target/`, carga `.env`, verifica los puertos y espera que cada servicio devuelva HTTP 200 y `status: UP` en `/actuator/health`. Flyway valida el historial de migraciones existente al iniciar.

Revisá estado y salud con:

```bash
bash scripts/servicios-docentes.sh status
curl -fsS http://localhost:8081/actuator/health
curl -fsS http://localhost:8082/actuator/health
curl -fsS http://localhost:8083/actuator/health
curl -fsS http://localhost:8084/actuator/health
curl -fsS http://localhost:8085/actuator/health
```

Para detener los servicios Java:

```bash
bash scripts/servicios-docentes.sh stop
```

Para detener la infraestructura:

```bash
docker compose down
```

## Alcance y funcionalidades fuera de esta entrega

La Etapa I incluye identidad y roles, gestión y publicación de eventos, inventario, compra de entradas con pago simulado y consulta administrativa de auditoría. La Etapa II incorpora recomendaciones personalizadas para clientes autenticados.

No se incluye la implementación de caché del catálogo, una pasarela de pago real, devoluciones, cancelaciones de compra, colas de venta, búsqueda avanzada, RAG, chatbot, LLM, preferencias declaradas por el cliente ni un frontend conectado. No se implementa una transición automática ni un endpoint para finalizar eventos.
