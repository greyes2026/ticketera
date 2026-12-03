package com.ticketera.identidad.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Registra un evento de auditoría: primero en la outbox local y, si eso falla, mediante publicación
 * directa a RabbitMQ con confirmación. Los logs nombran el tipo de evento y el correlationId, nunca el
 * contenido del evento ni el mensaje de la excepción.
 */
@Component
public class AuditRecorder {

    private static final Logger log = LoggerFactory.getLogger(AuditRecorder.class);

    private final AuditOutboxWriter outboxWriter;
    private final AuditDirectPublisher directPublisher;

    public AuditRecorder(AuditOutboxWriter outboxWriter, AuditDirectPublisher directPublisher) {
        this.outboxWriter = outboxWriter;
        this.directPublisher = directPublisher;
    }

    /** @return {@code true} si el evento quedó en la outbox o fue confirmado por el broker. */
    public boolean record(String correlationId, String eventType, String payload) {
        try {
            outboxWriter.insert(correlationId, eventType, payload);
            return true;
        } catch (RuntimeException exception) {
            log.warn("Auditoría: falló la persistencia local de {} (correlationId={}, causa={}); "
                    + "se intenta la publicación directa.", eventType, correlationId, exception.getClass().getSimpleName());
        }
        boolean published = directPublisher.publish(correlationId, eventType, payload);
        if (!published) {
            log.error("Auditoría: falló también la publicación directa de {} (correlationId={}).",
                    eventType, correlationId);
        }
        return published;
    }
}
