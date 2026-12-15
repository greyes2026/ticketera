# Deuda técnica conocida

Este documento registra limitaciones técnicas y funcionalidades pendientes identificadas durante el desarrollo de Ticketera. Se incluyen aspectos de consistencia entre servicios, funcionalidades de gestión de usuarios y mejoras de seguimiento operativo.

---

## 1. Bitácora - Límite de longitud de las rutas auditadas

- **Qué pasa:** El límite de longitud permitido para la ruta de una solicitud debe mantenerse alineado entre el contrato, la validación de `ms-identidad` y la persistencia de `ms-bitacora`.
- **Por qué importa:** Una diferencia entre esos límites puede provocar que una ruta aceptada por el emisor sea rechazada al registrarse en Bitácora, impidiendo conservar el correspondiente registro de auditoría.
- **Solución:** Verificar y establecer un único límite, aplicándolo de forma consistente en el contrato, la validación y la BD.
- **Impacto / Esfuerzo:** Medio / S (a estimar).
- **Listo cuando:** Los tres componentes aplican el mismo límite y existen pruebas para valores dentro y fuera del límite.

## 2. Identidad - Alta específica de organizadores

- **Qué pasa:** El registro público crea usuarios con rol `CLIENTE`. Para operar como organizador (`EVENT_OWNER`), un administrador debe asignarles posteriormente ese rol. No existe un flujo específico de registro de organizadores.
- **Por qué importa:** La habilitación de un organizador requiere una intervención administrativa adicional. Además, el esquema actual no contempla distinguir el alta de un organizador que no necesite operar también como cliente.
- **Solución:** Si se requiere autorregistro de organizadores, diseñar un flujo específico de solicitud y habilitación que permita asignar `EVENT_OWNER` sin exigir necesariamente el rol `CLIENTE` y conserve el control administrativo de los roles.
- **Impacto / Esfuerzo:** Medio / M (a estimar).
- **Listo cuando:** Existe un flujo definido y probado para solicitar y habilitar organizadores, con asignación controlada de roles.
- **Estado:** Esquema aceptado para el MVP; posible evolución funcional.

## 3. Identidad - Edición de datos de usuarios y clientes

- **Qué pasa:** `ms-identidad` no ofrece operaciones para modificar los datos del perfil de usuarios o clientes.
- **Por qué importa:** Los usuarios no pueden mantener actualizados sus datos mediante la API.
- **Solución:** Definir qué datos pueden modificarse e implementar las operaciones correspondientes, con sus validaciones y controles de acceso.
- **Impacto / Esfuerzo:** Medio / M (a estimar).
- **Listo cuando:** Los usuarios autorizados pueden modificar los datos definidos y existen pruebas de permisos, validaciones y persistencia.
- **Estado:** Funcionalidad no implementada en el alcance actual.

## 4. Identidad - Gestión de preferencias de clientes

- **Qué pasa:** Los clientes no disponen de funcionalidades para registrar, consultar o actualizar sus preferencias temáticas.
- **Por qué importa:** El sistema no puede utilizar los intereses declarados por los clientes para personalizar servicios como el recomendador.
- **Solución:** Definir una estructura de preferencias basada en las categorías del catálogo e implementar su consulta y actualización en `ms-identidad`.
- **Impacto / Esfuerzo:** Medio / M (a estimar).
- **Listo cuando:** Un cliente puede consultar y actualizar sus preferencias; los valores se validan contra las categorías acordadas y se comprueban permisos y persistencia.
- **Estado:** Funcionalidad pendiente; no implementada.

## 5. Recomendaciones - Personalización limitada al historial de compras

- **Qué pasa:** La versión actual del recomendador utiliza exclusivamente el historial de compras y las categorías de los eventos adquiridos. No utiliza preferencias declaradas por el cliente porque esa funcionalidad no está disponible en `ms-identidad`.
- **Por qué importa:** La solución cubre solo parcialmente el requerimiento de generar recomendaciones según el historial y las preferencias del cliente. Además, para quienes todavía no realizaron compras, no hay intereses declarados que permitan orientar las recomendaciones.
- **Solución:** Una vez implementada la gestión de preferencias en Identidad, incorporarlas como segunda fuente de entrada del recomendador y definir cómo combinar ambas señales.
- **Impacto / Esfuerzo:** Medio / M (a estimar).
- **Listo cuando:** El recomendador considera tanto el historial como las preferencias disponibles y cuenta con pruebas para clientes con ambas señales, con una sola y sin ninguna.
- **Estado:** Limitación funcional conocida, originada en la ausencia de gestión de preferencias en Identidad. El uso exclusivo del historial fue una decisión de alcance para la implementación actual.

## 6. Bitácora - Seguimiento operativo de los registros de auditoría

- **Qué pasa:** Falta completar la visibilidad operativa sobre los registros de auditoría que esperan confirmación, el tiempo que llevan pendientes y las publicaciones que debieron repetirse.
- **Por qué importa:** Sin esa información resulta más difícil detectar demoras o problemas sostenidos y diagnosticar su causa.
- **Solución:** Incorporar métricas que permitan conocer el estado del envío y procesamiento de los registros de auditoría, junto con mecanismos de alerta para situaciones relevantes.
- **Impacto / Esfuerzo:** Medio / M (a estimar).
- **Listo cuando:** Se puede consultar la cantidad y antigüedad de registros pendientes, las confirmaciones y las republicaciones; los problemas relevantes generan alertas verificables.
