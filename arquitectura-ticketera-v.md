# Ticketera --- Contexto de trabajo y plan de implementación

**Fecha:** 29/11/2026\
**Propósito:** preservar los acuerdos de trabajo para continuar el
proyecto en otro chat.

## 1. Decisión de enfoque

Se acuerda frenar la profundización documental y pasar a la
implementación. La documentación existente se considera una base
suficientemente desarrollada para comenzar a programar. No se busca
perfección documental ni completar todos los detalles técnicos antes de
escribir código.

### Regla para detener la implementación

Solo se debe frenar ante una cuestión concreta que demuestre alguna de
estas situaciones:

-   Contradicción real entre requisitos, contratos o decisiones
    aprobadas.
-   Omisión de una regla funcional necesaria para cumplir un
    comportamiento exigido.
-   Ambigüedad que impida tomar una decisión de implementación segura.
-   Incumplimiento de una restricción explícita de la cátedra o del
    proyecto.

Las elecciones internas de implementación que respeten las garantías
acordadas no deben convertirse automáticamente en bloqueantes ni
requerir aprobación conjunta previa.

No realizar nuevas auditorías generales ni Dry-runs exhaustivos por
defecto. Atender observaciones concretas que afecten una tarea durante
la implementación.

## 2. B1--B5 del Dry-run

Los cinco puntos siguientes **no deben tratarse como decisiones
conjuntas pendientes**. Los acuerdos funcionales y las garantías ya
establecidos se mantienen; los detalles técnicos delegados pueden
resolverse durante la implementación.

1.  **B1 --- Tipos de IDs:** UUID o BIGINT.
2.  **B2 --- Estructura física de Outbox:** campos y organización de las
    tablas.
3.  **B3 --- Mecanismo de coordinación compra-cierre:** mecanismo
    técnico para garantizar las invariantes acordadas.
4.  **B4 --- Almacenamiento de asientos numerados:** tablas específicas
    u otra representación, por ejemplo JSON.
5.  **B5 --- Política interna de Outbox:** timeout inicial y parámetros
    de polling.

**Importante:** B5 debe respetar lo ya aprobado en PARC-002. No reabrir
la cantidad máxima de reintentos ni el tratamiento de errores que ya
están acordados.

La decisión de UUID/BIGINT que se llegó a proponer en una conversación
no fue aprobada. No asumir UUID ni BIGINT como decisión vigente.

## 3. Baseline documental

Antes de implementar, realizar un `git commit` del baseline actual,
congelando las versiones vigentes de:

-   `contratos-v2.md`
-   `design.md`
-   `specs/`
-   `ADRs.md`
-   `tasks.md`

El usuario es quien dispone de las versiones actualizadas. No asumir que
copias o adjuntos anteriores son los vigentes. Si se necesita revisar
contenido, solicitar/usar las versiones actuales que comparta el
usuario.

El commit debe preservar el estado acordado; no implica reabrir ni
ampliar la documentación.

## 4. Distribución del trabajo

Los cuatro microservicios son:

1.  Identidad y Acceso.
2.  Eventos.
3.  Inventario y compras.
4.  Bitácora.

Distribución acordada:

  -----------------------------------------------------------------------
  Responsable                         Secciones/tareas
  ----------------------------------- -----------------------------------
  Usuario                             Tarea 0; secciones 2 y 3;
                                      coordinación de sección 5

  Cristian                            Secciones 1 y 4

  Ambos                               Pruebas focalizadas y correcciones
                                      de sus propios servicios

  Usuario como integrador             Integración multi-servicio y
                                      verificación final de sección 5
  -----------------------------------------------------------------------

## 5. Secuencia de implementación

### Etapa inicial --- Commit del baseline

Crear el commit Git con los documentos vigentes antes de iniciar la
implementación.

### Tarea 0 --- Esquemas Base y Estructura de Servicios

La ejecuta el usuario primero:

-   **0.1:** generar la estructura base de los cuatro proyectos Spring
    Boot, con sus puertos 8081--8084 y configuración base.
-   **0.2:** generar las migraciones SQL iniciales para las cuatro bases
    PostgreSQL, tomando como referencia los contratos, el diseño y los
    ADRs, sin incorporar lógica de negocio.

La tarea 0 es **Esquemas Base y Estructura de Servicios**. No
confundirla con la integración completa de la sección 5.

El esqueleto común debe permitir que ambos desarrolladores trabajen en
paralelo. Preparar la configuración común necesaria (por ejemplo,
integración de JWT, manejo de excepciones y RabbitMQ) sin introducir
acoplamiento innecesario entre microservicios ni inventar contratos
nuevos.

### Desarrollo en paralelo

-   El usuario implementa las secciones **2 y 3** mediante
    `/opsx:apply`, tarea por tarea.
-   Cristian implementa las secciones **1 y 4**, guiado por su agente de
    código y apoyado en el esqueleto común.
-   Cada integrante ejecuta pruebas focalizadas de sus servicios y
    dependencias durante el desarrollo.

### Sección 5 --- Integración y verificación

La sección 5 no se posterga íntegramente hasta el final: sus actividades
se distribuyen según dependencias.

-   **5.1 --- Entorno e integración:** el usuario prepara/coordina el
    entorno reproducible con Docker Compose, PostgreSQL, RabbitMQ,
    migraciones y datos/credenciales de prueba. Incorpora las cuatro
    implementaciones y verifica el flujo completo. La verificación
    integral depende de que estén disponibles los cuatro servicios.
-   **5.2 --- Contratos HTTP y RabbitMQ:** las pruebas focalizadas
    pueden ejecutarse durante el desarrollo por cada integrante. Las
    pruebas multi-servicio se ejecutan cuando estén disponibles las
    cuatro implementaciones.
-   **5.3 --- Exclusiones de alcance:** verificar al finalizar, sobre la
    implementación completa, que no se hayan incorporado funcionalidades
    expresamente excluidas.

Docker Compose para la integración de 5.1 no debe confundirse con la
estructura base de 0.1. Se puede preparar infraestructura y
configuración de desarrollo desde el comienzo, pero la integración y
validación completas pertenecen a 5.1.

## 6. Restricciones y forma de trabajo

-   No modificar archivos ni repositorio sin autorización expresa del
    usuario.
-   No ejecutar `/opsx:apply` sin autorización explícita.
-   Antes de ejecutar comandos de terminal o herramientas que accedan al
    repositorio/sistema de archivos, pedir autorización e indicar
    comando y finalidad. Esto incluye comandos de solo lectura.
-   Trabajar exclusivamente en `~/Proyectos/Ticketera`; no usar
    `~/Proyectos/Test`.
-   No asumir que un archivo adjunto anterior sigue vigente. El usuario
    proporciona las versiones actuales.
-   Diferenciar siempre los estados: **acuerdo aprobado en
    conversación**, **incorporado en archivos**, **diff verificado** y
    **aceptado con Keep**.
-   Avanzar de a una cuestión por vez y pedir aprobación explícita antes
    de pasar a otra cuando se estén tomando decisiones.
-   No reabrir acuerdos ya aprobados sin evidencia concreta de
    contradicción o incumplimiento.
-   Mantener el alcance MVP académico. No convertir detalles internos
    delegados en nuevos bloqueantes.

## 7. Punto de reanudación

El próximo paso práctico es:

1.  Confirmar que el usuario tiene listas las versiones vigentes de los
    documentos.
2.  Revisar el estado Git y preparar el commit del baseline, previa
    autorización explícita para los comandos.
3.  Ejecutar la tarea 0.1 y 0.2 según el procedimiento acordado, también
    con autorización explícita.
4.  Luego avanzar en paralelo con las secciones 2--3 del usuario y 1--4
    de Cristian.
5.  Acompañar el desarrollo con pruebas focalizadas y completar la
    integración multi-servicio de la sección 5 cuando corresponda.

**Principio rector:** dejar de buscar qué más podría detallarse en
teoría y concentrarse en implementar, probar e integrar. Solo detenerse
ante un problema concreto que afecte el cumplimiento de los acuerdos.
