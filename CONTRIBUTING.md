
# Guía de Contribución y Desarrollo (CONTRIBUTING.md)

Este documento establece las pautas de colaboración, el flujo de trabajo y los procedimientos operativos para el desarrollo de la **Etapa I del MVP de Ticketera**, trabajo final de Tópicos de Ingeniería de Software II.

**Integrantes del equipo:**
- Gustavo Reyes
- Cristian Gunther



> **Estado del documento:** esta es la versión inicial de la guía. Los comandos y procedimientos que todavía no están implementados se completarán y verificarán durante el desarrollo. No se deben considerar definitivos hasta entonces.

---

## 1. Flujo de trabajo (Git & Branching)

El desarrollo se realizará mediante un flujo de trabajo basado en ramas (*Feature Branch Workflow*), para mantener estable la rama principal (`main`).

- **Rama principal (`main`):** contiene el código integrado y apto para verificación. No se permiten commits ni `push` directos; los cambios ingresan exclusivamente mediante Pull Requests.
- **Ramas de funcionalidad (`feature/*`) y corrección (`fix/*`):** cada tarea se desarrolla en una rama propia, creada a partir de la versión actualizada de `main`. Por ejemplo: `feature/identity-login` o `fix/event-validation`.
- **Pull Requests (PR):** todo cambio destinado a `main` debe proponerse mediante un PR.
- **Revisión obligatoria:** ningún PR puede fusionarse sin la revisión y aprobación explícita del otro integrante. La aprobación debe incluir una justificación que indique qué aspectos se revisaron.

### 1.1. Plantilla del Pull Request

Se utilizará una plantilla común, ubicada en `.github/PULL_REQUEST_TEMPLATE.md`, para que todos los PR presenten la información de manera uniforme.

La plantilla incluirá estas secciones:

- Descripción general.
- Cambios realizados.
- Requisitos o tareas de OpenSpec relacionados.
- Cómo probar los cambios.
- Notas y dependencias.

### 1.2. Lista de verificación de la revisión

El integrante que revisa utilizará una lista de verificación ubicada en `.github/PR_REVIEW_CHECKLIST.md`.

La lista ayudará a comprobar, según corresponda a cada cambio:

- Que el PR tenga relación con los requisitos o tareas declarados.
- Que los cambios sean coherentes con el alcance y el diseño acordados.
- Que se hayan considerado las pruebas pertinentes.
- Que no se incorporen secretos, credenciales ni configuraciones locales.
- Que la documentación necesaria esté actualizada.

La lista se ajustará cuando el proyecto tenga código y procedimientos concretos que permitan definir verificaciones adicionales.

---

## 2. Requisitos del entorno de desarrollo

Para trabajar localmente en los servicios del proyecto se requiere:

- **Java Development Kit (JDK):** versión 21.
- **Maven:** gestor de dependencias y herramienta de compilación. Se confirmará si se utilizará Maven Wrapper en el proyecto.
- **Docker Engine y Docker Compose:** para ejecutar la infraestructura y el entorno de la aplicación.
- **Git:** para el control de versiones.
- **Visual Studio Code:** entorno de desarrollo recomendado; se pueden utilizar otros IDE compatibles.

PostgreSQL y RabbitMQ forman parte de la infraestructura que se ejecutará mediante contenedores. No se establece como requisito instalarlos directamente en el sistema operativo anfitrión.

---

## 3. Despliegue local (Docker Compose)

La ejecución local y la verificación del proyecto se organizarán mediante Docker Compose. Este será también el mecanismo de referencia para que los docentes puedan levantar el entorno y probar la aplicación.

**Decisiones ya establecidas:**

- PostgreSQL será la tecnología de persistencia.
- Los servicios tendrán bases de datos lógicas separadas, aunque se utilice una misma instancia de PostgreSQL en el entorno académico.
- RabbitMQ se utilizará para la comunicación asíncrona prevista.
- La configuración se realizará mediante variables de entorno; no se deben incluir credenciales reales en el repositorio.

**Procedimientos pendientes de implementación y verificación:**

- Comando para iniciar el entorno.
- Comando para detenerlo conservando los datos.
- Procedimiento para reiniciarlo desde cero, indicando expresamente cuándo se eliminan los volúmenes y los datos persistidos.
- Comandos para consultar el estado y los registros de los contenedores.

Los comandos definitivos se incorporarán cuando exista el archivo `docker-compose.yml` y se haya comprobado su funcionamiento.

---

## 4. Ejecución de pruebas

Antes de solicitar la integración de un cambio, el autor deberá ejecutar las pruebas pertinentes y describir en el PR cómo verificarlo.

Se contemplan los siguientes tipos de pruebas:

- **Pruebas unitarias:** verifican de manera aislada la lógica de los componentes.
- **Pruebas de integración:** verifican la interacción entre componentes y sus dependencias.
- **Pruebas HTTP:** verifican los endpoints de las APIs, sus solicitudes, respuestas y códigos de estado.

También se deberán verificar los escenarios relevantes de concurrencia e idempotencia del proceso de compra, de acuerdo con los requisitos del proyecto.

Los comandos y las condiciones necesarias para ejecutar cada tipo de prueba se documentarán cuando estén implementados y comprobados. La estrategia concreta de ejecución de las pruebas de integración se definirá durante el desarrollo.

---

## 5. Integración continua (CI)

Se prevé utilizar **GitHub Actions** para ejecutar verificaciones automáticas sobre el código alojado en GitHub, especialmente ante la apertura o actualización de Pull Requests dirigidos a `main`.

La Integración Continua (CI) consiste en obtener el código del repositorio y ejecutar automáticamente las comprobaciones configuradas. No equivale a desplegar la aplicación ni a subir el código a un contenedor.

Las validaciones previstas incluyen:

- Compilación del proyecto.
- Ejecución de las pruebas automatizadas que estén incorporadas al pipeline.
- Otras verificaciones de calidad y configuración que se definan durante el desarrollo.
- Detección de credenciales o secretos expuestos, si se configura una herramienta específica para ello.

El resultado de estas verificaciones quedará asociado al PR y servirá como información para decidir su integración.

La configuración concreta del pipeline, sus disparadores y sus controles obligatorios se documentarán una vez implementados.

---

## 6. Próximos pasos

A medida que avance la implementación, esta guía se completará con los comandos reales, los scripts de automatización y las instrucciones específicas que necesiten los integrantes del equipo para desarrollar, probar e integrar cambios.

Antes de la entrega, se verificará que los procedimientos documentados puedan reproducirse desde un entorno limpio utilizando Docker Compose.
