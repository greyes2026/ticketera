# Ticketera Virtual — Etapa I

## Integrantes

| Nombre | Email |
|--------|-------|
| Gustavo Reyes | gustavo.reyes@protonmail.com |
| Cristian Gunther | cristianwalter@gmail.com |

## Descripción

Backend de una ticketera para gestionar usuarios, eventos, inventario, compras y auditoría.
Este README resume el estado implementado y sirve como índice de entrada a sus recursos.

## Proyecto y stack

Etapa I entrega un MVP distribuido en cuatro microservicios Spring Boot. Los endpoints
protegidos validan JWT RS256; RabbitMQ transporta flujos asíncronos entre
servicios y PostgreSQL mantiene datos separados por dominio.

| Tecnología | Uso comprobado |
|---|---|
| Java 21 y Spring Boot 3.5.7 | Implementación de los cuatro servicios. |
| Spring Web, Security y Data JPA | APIs HTTP, autorización y persistencia. |
| PostgreSQL 16 y Flyway | Bases de datos y migraciones de esquema. |
| RabbitMQ 3 | Publicación de eventos de dominio y replicación de auditoría. |
| Docker Compose | Levanta PostgreSQL y RabbitMQ para desarrollo local. |
| Maven | Cada microservicio tiene su propio `pom.xml`; no hay POM raíz ni Maven Wrapper. |

`ms-eventos` tiene configurada la conexión a Redis 7, pero el catálogo todavía no usa caché.
Redis es opcional y no forma parte del Compose raíz; ver [Redis local](#redis-local-opcional).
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

PostgreSQL y RabbitMQ escuchan, respectivamente, en los puertos 5432 y 5672. Compose
también publica la consola de administración de RabbitMQ en 15672.

### Distribución de responsabilidades de implementación

La siguiente tabla identifica al responsable de implementación de cada microservicio y las tareas de OpenSpec realizadas por cada integrante. Las tareas transversales se identifican por separado.

| Microservicio / ámbito       | Responsable de implementación | Tareas                  |
| ---------------------------- | ----------------------------- | ----------------------- |
| Estructura base de servicios | Gustavo                       | 0.1, 0.2, 0.3           |
| Identidad y acceso           | Cristian                      | 1.1, 1.2, 1.3, 1.4      |
| Gestión de eventos           | Gustavo                       | 2.1, 2.2, 2.3, 2.4      |
| Inventario y compras         | Gustavo                       | 3.1, 3.2, 3.3, 3.4, 3.5 |
| Bitácora y auditoría         | Cristian                      | 4.1, 4.2, 4.3, 4.4      |
| Integración del MVP          | Gustavo                      | 5.1, 5.2, 5.3           |

### Estructura del repositorio

```text
.
├── ms-identidad/       # API, seguridad y migraciones de identidad
├── ms-eventos/         # API, publicación y modelo de eventos
├── ms-ventas/          # API, inventario, compras y tickets
├── ms-bitacora/        # consumidor y consulta de auditoría
├── docs/
│   ├── openapi/        # especificaciones HTTP por servicio
│   └── mockups/        # prototipo HTML estático
├── openspec/
│   ├── specs/
│   │   ├── audit-logging/
│   │   ├── event-management/
│   │   ├── identity-access/
│   │   └── sales-inventory/
│   ├── changes/
│   │   └── archive/
│   │       └── 2026-12-12-etapa-i-ticketera-core/
│   ├── ADRs.md
│   └── config.yaml
├── fuentes/
│   ├── DEUDA-TECNICA.md
│   ├── EXPLORACION-ETAPA-I.md
│   └── Enunciado-TP-2026.md
├── scripts/            # utilidad de ejecución local
├── docker-compose.yml  # PostgreSQL y RabbitMQ
└── init-databases.sql  # bases locales de cada microservicio
```

### Comunicación entre servicios

- Al publicar un evento, Eventos envía por RabbitMQ los comandos para inicializar y activar
  el inventario de Ventas; Ventas devuelve resultados y Eventos actualiza el estado.
- Durante la despublicación, Eventos solicita a Ventas el cierre de ventas por HTTP.
  Ventas consulta a Eventos por HTTP para verificar la existencia de un evento cuando lo
  necesita. Son integraciones internas, no pantallas ni APIs de consumidor final.
- Identidad y Bitácora publican eventos de auditoría mediante RabbitMQ; Bitácora los
  persiste y ofrece su consulta administrativa. La emisión HTTP instrumentada actualmente
  está en esos dos servicios; no se debe asumir cobertura uniforme de Eventos y Ventas.

## Funcionalidades implementadas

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

### Redis local (opcional)

Redis 7 se ejecuta como un contenedor independiente, fuera del Compose raíz:

```bash
docker run -d --name ticketera-redis -p 127.0.0.1:6379:6379 redis:7
```

El puerto se publica solo en `127.0.0.1` porque el contenedor no tiene contraseña. Para comprobar que responde (`PONG`) y para eliminarlo:

```bash
docker exec ticketera-redis redis-cli ping
docker rm -f ticketera-redis
```

`ms-eventos` admite estas variables de entorno, todas opcionales:

| Variable | Valor inicial | Uso |
|---|---|---|
| `SPRING_DATA_REDIS_HOST` | `127.0.0.1` | Host de Redis. |
| `SPRING_DATA_REDIS_PORT` | `6379` | Puerto de Redis. |
| `SPRING_DATA_REDIS_CONNECT_TIMEOUT` | `1s` | Espera máxima para conectarse. |
| `SPRING_DATA_REDIS_TIMEOUT` | `1s` | Espera máxima de respuesta. |

`ms-eventos` inicia y responde `UP` en `/actuator/health` aunque Redis esté apagado; ese endpoint no informa el estado de Redis.

La prueba de conexión se omite por defecto. Para ejecutarla, usá un Redis descartable en el puerto 6380:

```bash
docker run -d --rm --name ticketera-redis-it -p 127.0.0.1:6380:6379 redis:7
EVENTOS_REDIS_IT_ENABLED=true mvn -f ms-eventos/pom.xml test -Dtest=RedisConnectionTest
docker stop ticketera-redis-it
```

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

Compilá los cuatro microservicios:

```bash
for servicio in ms-identidad ms-eventos ms-ventas ms-bitacora; do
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
```

Para detener los servicios Java:

```bash
bash scripts/servicios-docentes.sh stop
```

Para detener la infraestructura:

```bash
docker compose down
```

## Documentación y recursos

| Recurso | Contenido |
|---|---|
| [docs/openapi/](docs/openapi/) | OpenAPI 3.0.3 de [Identidad](docs/openapi/identidad.yaml), [Eventos](docs/openapi/eventos.yaml), [Ventas](docs/openapi/ventas.yaml) y [Bitácora](docs/openapi/bitacora.yaml). |
| [docs/mockups/](docs/mockups/) | Prototipo estático y navegable para visualizar recorridos, pantallas y permisos. No llama al backend ni ejecuta operaciones. |
| [scripts/](scripts/) | `servicios-docentes.sh` inicia, detiene y consulta el estado de los microservicios. |
| [openspec/specs/](openspec/specs/) | Especificaciones vigentes de Identidad, Eventos, Ventas y Bitácora. |
| [openspec/ADRs.md](openspec/ADRs.md) | Decisiones y parches de MVP aprobados. |
| [Change archivado de Etapa I](openspec/changes/archive/2026-12-12-etapa-i-ticketera-core/) | [Propuesta](openspec/changes/archive/2026-12-12-etapa-i-ticketera-core/proposal.md), [diseño](openspec/changes/archive/2026-12-12-etapa-i-ticketera-core/design.md), [tareas](openspec/changes/archive/2026-12-12-etapa-i-ticketera-core/tasks.md) y registro de la etapa completada. |
| [contratos-v2.md](openspec/changes/archive/2026-12-12-etapa-i-ticketera-core/contratos-v2.md) | Contrato de mensajes e integraciones entre servicios. |
| [fuentes/DEUDA-TECNICA.md](fuentes/DEUDA-TECNICA.md) | Limitaciones conocidas y aspectos pendientes de evolución. |
| [fuentes/EXPLORACION-ETAPA-I.md](fuentes/EXPLORACION-ETAPA-I.md) | Exploración inicial del MVP: criterios, decisiones y contratos de alto nivel que antecedieron al diseño y la implementación. Documento histórico, no normativo. |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Pautas de contribución del repositorio. |
| [CREDENCIALES-EVALUACION.md](CREDENCIALES-EVALUACION.md) | Usuarios y contraseñas de las cuentas de evaluación y sus roles. |
| [database/backup/](database/backup/) | Respaldos PostgreSQL de las cuatro bases de datos, preparados para restaurar el entorno de evaluación. |

## Alcance de Etapa I

Incluye identidad y roles, gestión y publicación de eventos, inventario, compra de entradas
con pago simulado y consulta administrativa de auditoría. No incluye una pasarela de pago
real, devoluciones, cancelaciones de compra, búsqueda avanzada ni un frontend conectado.
No se implementa una transición automática ni un endpoint para finalizar eventos.
