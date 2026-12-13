package com.ticketera.identidad.audit;

import com.ticketera.identidad.audit.AuditOutboxRepository.PendingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Retransmisor de la outbox de auditoría (tarea 4.2, lado emisor). Publica en {@code ticketera.audit} los eventos
 * sin ACK de Bitácora cuyo último intento venció, con confirmación del broker y verificación de ruta.
 * <p>La confirmación de RabbitMQ solo registra el intento: el evento sigue pendiente hasta el ACK de aplicación
 * (contratos-v2.md:423, 433). Sin ACK, se reenvía el mismo payload al vencer {@code audit.relay.retry-after},
 * sin límite de intentos. Si un envío no se confirma, el ciclo se interrumpe y el resto queda para el siguiente.
 * <p>No abre transacciones: cada lectura y actualización es independiente y ninguna queda abierta mientras se
 * espera la confirmación del broker. Asume una sola instancia por servicio (MVP).
 */
@Component
public class AuditOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(AuditOutboxRelay.class);

    private final AuditOutboxRepository repository;
    private final AuditDirectPublisher publisher;
    private final Duration retryAfter;
    private final int batchSize;

    public AuditOutboxRelay(AuditOutboxRepository repository, AuditDirectPublisher publisher,
                            @Value("${audit.relay.retry-after:60s}") Duration retryAfter,
                            @Value("${audit.relay.batch-size:50}") int batchSize) {
        this.repository = repository;
        this.publisher = publisher;
        this.retryAfter = retryAfter;
        this.batchSize = batchSize;
    }

    /** @return cantidad de eventos de este ciclo que RabbitMQ confirmó y enrutó. */
    public int relayDue() {
        List<PendingEvent> due;
        try {
            due = repository.findDue(Instant.now().minus(retryAfter), batchSize);
        } catch (RuntimeException exception) {
            log.warn("Auditoría: no se pudieron leer los eventos pendientes de la outbox (causa={}); "
                    + "se reintenta en el próximo ciclo.", exception.getClass().getSimpleName());
            return 0;
        }

        int confirmed = 0;
        for (PendingEvent event : due) {
            boolean published = publisher.publish(event.correlationId(), event.eventType(), event.payload());
            try {
                repository.markAttempted(event.id(), Instant.now());
            } catch (RuntimeException exception) {
                log.warn("Auditoría: no se pudo registrar el intento de {} (correlationId={}, causa={}); "
                                + "se reintenta en el próximo ciclo.", event.eventType(), event.correlationId(),
                        exception.getClass().getSimpleName());
                return confirmed;
            }
            if (!published) {
                log.warn("Auditoría: RabbitMQ no confirmó {} (correlationId={}); queda pendiente y se "
                        + "interrumpe el ciclo.", event.eventType(), event.correlationId());
                break;
            }
            confirmed++;
        }
        return confirmed;
    }
}
