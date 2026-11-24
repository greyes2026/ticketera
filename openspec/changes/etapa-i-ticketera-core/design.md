# Design

## Context

La Primera Entrega se implementa como microservicios independientes: identidad, eventos, entradas/ventas y bitácora. Cada servicio conserva su propia base de datos y participa únicamente en las comunicaciones REST y RabbitMQ que le corresponden, según los contratos definidos en `contratos-v2.md`.

## Goals / Non-Goals

**Goals:**
- Implementar los flujos core de identidad, eventos, inventario, compras y auditoría.
- Mantener consistencia local mediante transacciones y outbox donde lo exige el contrato.
- Preservar idempotencia, correlación y resultados históricos acordados.

**Non-Goals:**
- Devoluciones, colas masivas, recomendaciones, búsqueda avanzada, cache o stress test.
- Añadir estados, endpoints o transición automática para `FINALIZADO` en Etapa I.

## Decisions

### Separación por microservicio
Cada dominio conserva su información local y no comparte tablas. La comunicación se limita a JWT, HTTP interno con credencial de servicio y mensajería RabbitMQ según los contratos.

### Identidad y autorización
Identidad emite JWT RS256 con `sub`, `roles` y vencimiento. Los servicios protegidos cargan la clave pública al iniciar y validan localmente.

### Búsqueda administrativa de clientes (`ms-identidad`)
- Exponer `GET /api/v1/users?email={email}`, protegido por autenticación y rol administrativo.
- Buscar por coincidencia exacta de email y devolver únicamente usuarios con rol `CLIENTE`.
- No implementar listados generales ni búsquedas parciales.
- La respuesta no debe incluir contraseñas ni hashes.

### Publicación de eventos (`ms-eventos`)
Eventos gestiona la versión, el intento, la correlación lógica y los reintentos. Entradas/Ventas aplica la inicialización íntegra y devuelve resultados históricos o permanentes según corresponda.

Para la publicación hacia RabbitMQ:
- Utilizar publisher confirms para verificar la aceptación del mensaje por el broker.
- Verificar también el enrutamiento mediante `mandatory` y gestionar los mensajes devueltos (*returned messages*), ya que un publisher confirm por sí solo no garantiza que el mensaje haya llegado a una cola.

### Compras e inventario
Entradas/Ventas valida la selección completa dentro de una transacción local, conserva el resultado de idempotencia y evita cambios parciales ante errores funcionales.

### Emisión y registro de auditoría
- Los servicios emisores mantienen el flujo normal de auditoría mediante persistencia en su outbox local y publicación desacoplada hacia RabbitMQ.
- Si falla la persistencia local del outbox:
  - Para `INICIADA`, el servicio emisor intenta la publicación directa a RabbitMQ y espera publisher confirm. Si también falla, responde `503` sin ejecutar la autenticación ni la lógica de negocio.
  - Para `CIERRE`, el servicio emisor intenta la publicación directa a RabbitMQ. Si también falla, informa el error operativo y conserva la respuesta funcional.
- `ms-bitacora` consume los mensajes, deduplica por correlación y tipo de evento, persiste centralmente y responde con ACK después de la persistencia.
- Simplificar casuísticas secundarias de auditoría para la primera entrega, preservando el registro del camino feliz.

### Decisiones cerradas del alcance
- No se implementa transición ni endpoint para `FINALIZADO`; solo se conserva su tratamiento definido en contratos.
- El disparador determinista del pago rechazado es una decisión interna de prueba de `ms-ventas`, no una ambigüedad de alcance.
- La publicación de eventos de auditoría usa la conexión estándar al broker acordada; no se agrega autenticación extra a nivel de mensaje.

## Risks / Trade-offs

- [Publicación y timeout inciertos] → La transición y el reintento deben distinguir confirmación del broker de procesamiento persistido.
- [Inconsistencia cerrada entre Eventos y Entradas/Ventas] → Las solicitudes explícitas posteriores permiten recuperar la despublicación; no se agregan reintentos automáticos.
- [Fallo posterior de auditoría] → La operación de negocio conserva su respuesta funcional y el cierre puede quedar identificable como incompleto.
