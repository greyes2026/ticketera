package com.ticketera.identidad.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Registra un evento de auditoría: primero en la outbox local y, si eso falla, mediante publicación
 * directa a RabbitMQ con confirmación. Los logs nombran el tipo de evento y el correlationId, nunca el
 * contenido del evento ni el mensaje de la excepción.
 *
 * <p>Si la conexión de publicación vigente está bloqueada por el broker (aviso ya recibido), omite el respaldo
 * directo sin iniciar el envío (B1, etapa 2a): para INICIADA se responde 503 y un CIERRE omitido no cambia la
 * respuesta.
 */
@Component
public class AuditRecorder {

    private static final Logger log = LoggerFactory.getLogger(AuditRecorder.class);

    private final AuditOutboxWriter outboxWriter;
    private final AuditDirectPublisher directPublisher;
    private final AuditPublishConnectionState publishConnectionState;

    public AuditRecorder(AuditOutboxWriter outboxWriter, AuditDirectPublisher directPublisher,
                         AuditPublishConnectionState publishConnectionState) {
        this.outboxWriter = outboxWriter;
        this.directPublisher = directPublisher;
        this.publishConnectionState = publishConnectionState;
    }

    /** @return {@code true} si el evento quedó en la outbox o fue confirmado por el broker. */
    public boolean record(String correlationId, String eventType, String payload) {
        String cause;
        try {
            outboxWriter.insert(correlationId, eventType, payload);
            return true;
        } catch (RuntimeException exception) {
            cause = exception.getClass().getSimpleName();
        }
        if (publishConnectionState.isCurrentConnectionBlocked()) {
            log.error("Auditoría: falló la persistencia local de {} (correlationId={}, causa={}) y la conexión de "
                    + "publicación está bloqueada por el broker; se omite la publicación directa.", eventType,
                    correlationId, cause);
            return false;
        }
        log.warn("Auditoría: falló la persistencia local de {} (correlationId={}, causa={}); "
                + "se intenta la publicación directa.", eventType, correlationId, cause);
        boolean published = directPublisher.publish(correlationId, eventType, payload);
        if (!published) {
            log.error("Auditoría: falló también la publicación directa de {} (correlationId={}).",
                    eventType, correlationId);
        }
        return published;
    }
}
