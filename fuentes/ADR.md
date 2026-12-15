# Architecture Decision Records (ADR)

## Índice

1.  ADR-001 --- Arquitectura backend basada en microservicios.
2.  ADR-002 --- PostgreSQL como fuente de verdad transaccional.
3.  ADR-003 --- Mensajería asíncrona con RabbitMQ y Outbox.
4.  ADR-004 --- Autenticación con JWT RS256.
5.  ADR-005 --- Recomendador como servicio desacoplado y opcional.
6.  ADR-006 --- Recomendador inicial basado en reglas, sin RAG ni
    chatbot.
7.  ADR-007 --- Historial de compras como señal de personalización.

------------------------------------------------------------------------

# ADR-001: Arquitectura backend basada en microservicios

-   **Estado:** Aceptado
-   **Fecha:** No registrada; documentado retrospectivamente.
-   **Decisores:** No consta en la documentación disponible.
-   **Documentado por:** Registro retrospectivo.
-   **Relacionado con:** ADR-002, ADR-003 y ADR-004.

## Contexto

La ticketera requiere separar responsabilidades funcionales y ofrecer
una API de backend consumida por un frontend desacoplado. El proyecto
tiene un alcance académico y un equipo reducido.

## Opciones consideradas

-   **Aplicación monolítica:** concentrar las capacidades en una única
    aplicación.
-   **Microservicios:** separar responsabilidades en servicios con APIs
    delimitadas.

## Decisión

Organizar el backend en microservicios con responsabilidades
diferenciadas: Identidad, Eventos, Ventas y Bitácora. En la Etapa II se
incorporó Recomendaciones como servicio independiente.

## Consecuencias

-   **Positivas:** Separación de responsabilidades y contratos
    explícitos entre servicios.
-   **Negativas:** Mayor complejidad de integración, despliegue,
    configuración y diagnóstico de fallos.
-   **Deuda técnica:** Mejorar la observabilidad y validar escenarios de
    recuperación entre servicios.

------------------------------------------------------------------------

# ADR-002: PostgreSQL como fuente de verdad transaccional

-   **Estado:** Aceptado
-   **Fecha:** No registrada; documentado retrospectivamente.
-   **Decisores:** No consta en la documentación disponible.
-   **Documentado por:** Registro retrospectivo.
-   **Relacionado con:** ADR-001.

## Contexto

La gestión de eventos, inventario y compras requiere persistencia
consistente. La disponibilidad de localidades y la confirmación de
compras no deben depender de datos efímeros.

## Opciones consideradas

-   **Base de datos relacional:** utilizar PostgreSQL para los datos
    transaccionales.
-   **Base de datos no relacional:** utilizar otro modelo de
    persistencia como almacenamiento principal.

## Decisión

Utilizar PostgreSQL como fuente de verdad para los datos transaccionales
del sistema.

## Consecuencias

-   **Positivas:** Transacciones, restricciones e integridad referencial
    para operaciones críticas.
-   **Negativas:** Los cambios de esquema requieren migraciones y
    coordinación con la evolución del código.
-   **Deuda técnica:** Mantener migraciones versionadas y validar
    escenarios de concurrencia y recuperación.

------------------------------------------------------------------------

# ADR-003: Mensajería asíncrona con RabbitMQ y Outbox

-   **Estado:** Aceptado
-   **Fecha:** No registrada; documentado retrospectivamente.
-   **Decisores:** No consta en la documentación disponible.
-   **Documentado por:** Registro retrospectivo.
-   **Relacionado con:** ADR-001.

## Contexto

Los servicios necesitan intercambiar eventos sin depender del
procesamiento inmediato del consumidor. También se debe reducir el
riesgo de perder mensajes cuando una operación de negocio se confirma en
la BD y falla su publicación.

## Opciones consideradas

-   **Comunicación síncrona:** invocar directamente al servicio
    consumidor.
-   **Mensajería asíncrona:** publicar eventos mediante un broker.
-   **Mensajería asíncrona con Outbox:** persistir el mensaje pendiente
    junto con la operación de negocio y publicarlo posteriormente.

## Decisión

Utilizar RabbitMQ para la comunicación asíncrona y el patrón Outbox para
los mensajes que requieren persistencia y publicación posterior. Los
contratos contemplan confirmaciones del publisher, publicación
obligatoria, reintentos y DLQ.

## Consecuencias

-   **Positivas:** Menor acoplamiento temporal entre servicios y
    posibilidad de recuperar publicaciones pendientes.
-   **Negativas:** El procesamiento es eventualmente consistente y
    requiere gestionar duplicados, reintentos, confirmaciones y mensajes
    fallidos.
-   **Deuda técnica:** Completar la validación de resiliencia y mejorar
    la observabilidad del procesamiento.

------------------------------------------------------------------------

# ADR-004: Autenticación con JWT RS256

-   **Estado:** Aceptado
-   **Fecha:** No registrada; documentado retrospectivamente.
-   **Decisores:** No consta en la documentación disponible.
-   **Documentado por:** Registro retrospectivo.
-   **Relacionado con:** ADR-001.

## Contexto

Los servicios necesitan validar identidad y roles sin depender de una
sesión compartida ni consultar a Identidad en cada solicitud.

## Opciones consideradas

-   **Sesiones centralizadas:** validar la sesión mediante un componente
    central.
-   **Tokens firmados:** emitir tokens que los servicios puedan validar
    localmente.

## Decisión

Utilizar JWT firmado con RS256. `ms-identidad` emite los tokens y los
servicios validan la firma con la clave pública configurada mediante
`JWT_PUBLIC_KEY`. El token incluye sujeto, roles y expiración.

## Consecuencias

-   **Positivas:** Validación local de tokens y separación entre emisión
    y verificación.
-   **Negativas:** La distribución y rotación de claves requiere
    coordinación; la revocación inmediata no se obtiene automáticamente.
-   **Deuda técnica:** Mantener segura la gestión de claves y definir un
    procedimiento de rotación.

------------------------------------------------------------------------

# ADR-005: Recomendador como servicio desacoplado y opcional

-   **Estado:** Aceptado
-   **Fecha:** No registrada; documentado retrospectivamente.
-   **Decisores:** No consta en la documentación disponible.
-   **Documentado por:** Registro retrospectivo.
-   **Relacionado con:** ADR-001, ADR-006 y ADR-007.

## Contexto

Las recomendaciones agregan una capacidad complementaria. Su
indisponibilidad no debe impedir las operaciones principales de la
ticketera, como comprar o consultar el catálogo.

## Opciones consideradas

-   **Integrar recomendaciones en un servicio transaccional:** compartir
    despliegue y ciclo de vida con una capacidad central.
-   **Separar recomendaciones:** aislar la funcionalidad y evitar que su
    disponibilidad condicione las operaciones principales.

## Decisión

Implementar `ms-recomendaciones` como servicio independiente y opcional.
Su fallo no debe bloquear compras ni navegación del catálogo.

## Consecuencias

-   **Positivas:** Aislamiento funcional y evolución del recomendador
    sin intervenir el flujo transaccional de compras.
-   **Negativas:** Se agrega comunicación entre servicios y un
    componente adicional que operar y monitorear.
-   **Deuda técnica:** Mejorar la observabilidad y evaluar nuevas
    señales de personalización cuando estén disponibles.

------------------------------------------------------------------------

# ADR-006: Recomendador inicial basado en reglas, sin RAG ni chatbot

-   **Estado:** Aceptado
-   **Fecha:** No registrada; documentado retrospectivamente.
-   **Decisores:** No consta en la documentación disponible.
-   **Documentado por:** Registro retrospectivo.
-   **Relacionado con:** ADR-005 y ADR-007.

## Contexto

Para la primera implementación de recomendaciones se necesitaba una
solución acotada, verificable y compatible con el tiempo y el alcance
del TP. Incorporar recuperación semántica, generación mediante LLM o una
interfaz conversacional habría agregado componentes y complejidad que no
eran necesarios para demostrar la funcionalidad inicial.

## Opciones consideradas

-   **Recomendador basado en reglas:** utilizar señales disponibles y
    criterios explícitos de puntuación.
-   **RAG y LLM:** recuperar información contextual y generar
    recomendaciones mediante un modelo.
-   **Chatbot:** ofrecer recomendaciones mediante una interacción
    conversacional.

## Decisión

Implementar inicialmente un recomendador basado en reglas, con
puntuación por coincidencia de categoría. No incorporar RAG, LLM ni
chatbot en esta entrega. Estas capacidades quedan fuera del alcance
actual, no descartadas como evolución futura.

## Consecuencias

-   **Positivas:** Comportamiento sencillo de explicar, probar y
    mantener; menor complejidad de infraestructura y operación.
-   **Negativas:** Personalización limitada a las señales y reglas
    implementadas; no comprende consultas en lenguaje natural ni realiza
    recuperación semántica.
-   **Deuda técnica:** Evaluar técnicas semánticas o conversacionales
    solo si existe una necesidad funcional que justifique su
    complejidad.

------------------------------------------------------------------------

# ADR-007: Historial de compras como única fuente de entrada para la personalización del recomendador

-   **Estado:** Aceptado
-   **Fecha:** No registrada; documentado retrospectivamente.
-   **Decisores:** No consta en la documentación disponible.
-   **Documentado por:** Registro retrospectivo.
-   **Relacionado con:** ADR-005, ADR-006 y deuda técnica de gestión de
    preferencias en Identidad.

## Contexto

La consigna de la cátedra establecía generar recomendaciones
personalizadas de eventos según el historial y las preferencias del
cliente. Sin embargo, `ms-identidad` no disponía de funcionalidades para
registrar, consultar ni actualizar las preferencias temáticas de los
clientes.

La ausencia de esa funcionalidad ---registrada como deuda técnica de
Identidad--- impedía disponer de una de las dos fuentes de información
solicitadas.

## Opciones consideradas

-   **Esperar a implementar preferencias en Identidad:** completar
    primero esa funcionalidad y luego integrar ambas fuentes en el
    recomendador.
-   **Utilizar el historial de compras disponible:** implementar la
    personalización con la información que ya exponía `ms-ventas`.

## Decisión

Implementar el recomendador utilizando el historial de compras como 
única fuente de entrada para la personalización, porque no se disponía 
de las preferencias del cliente en ms-identidad y no se contaba con 
tiempo suficiente para esperar a implementar esa funcionalidad.

Por lo tanto, la solución entregada cubre la personalización basada en
el historial de compras, pero **no satisface íntegramente el
requerimiento de la cátedra**, que solicitaba considerar tanto el
historial como las preferencias del cliente.

## Consecuencias

-   **Positivas:** Se reutiliza información existente en Ventas y se
    implementa una personalización funcional sin duplicar el historial
    ni crear una fuente de preferencias alternativa.
-   **Negativas:** La solución cubre solo una parte del requerimiento 
    académico. No considera intereses declarados por el cliente y, al 
    utilizar exclusivamente el historial de compras, la personalización 
    depende de que existan compras anteriores.
-   **Deuda técnica:** Implementar en Identidad la gestión de
    preferencias temáticas y luego integrarlas como segunda fuente de
    entrada del recomendador. Definir el comportamiento para clientes
    sin historial, con preferencias disponibles o sin ninguna de las dos
    señales.

