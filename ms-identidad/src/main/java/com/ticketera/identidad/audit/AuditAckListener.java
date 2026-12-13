package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;

/**
 * Recibe el ACK de aplicación de Bitácora ({@code service}, {@code correlationId}, {@code eventType};
 * contratos-v2.md:366, 423) y marca como centralizado el evento de la outbox.
 * <p>Nunca lanza excepciones, así que cada ACK se confirma una sola vez y no se reencola:
 * <ul>
 *   <li>un ACK mal formado, de otro servicio o de un tipo desconocido se descarta;</li>
 *   <li>un ACK sin evento pendiente (duplicado, o de un evento enviado por la publicación directa de
 *       respaldo) no cambia nada;</li>
 *   <li>si la base falla, el evento queda pendiente y el próximo reenvío genera otro ACK.</li>
 * </ul>
 * Los logs no incluyen el cuerpo del mensaje.
 */
@Component
public class AuditAckListener {

    private static final Logger log = LoggerFactory.getLogger(AuditAckListener.class);
    private static final int MAX_CORRELATION_ID_LENGTH = 255;

    record Ack(String correlationId, String eventType) {
    }

    private final AuditOutboxRepository repository;
    private final ObjectMapper objectMapper;

    public AuditAckListener(AuditOutboxRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = "${audit.ack.queue:identity.audit.ack}",
            containerFactory = AuditAckListenerConfig.CONTAINER_FACTORY,
            autoStartup = "${audit.ack.listener.enabled:true}")
    public void onAck(Message message) {
        Ack ack = parse(message);
        if (ack == null) {
            return;
        }
        try {
            if (repository.markCentralized(ack.correlationId(), ack.eventType(), Instant.now()) == 0) {
                log.debug("Auditoría: ACK sin evento pendiente en la outbox (correlationId={}, eventType={}); "
                        + "no cambia nada.", ack.correlationId(), ack.eventType());
            }
        } catch (RuntimeException exception) {
            log.warn("Auditoría: no se pudo aplicar el ACK de {} (correlationId={}, causa={}); el evento queda "
                            + "pendiente y el próximo reenvío generará otro ACK.", ack.eventType(), ack.correlationId(),
                    exception.getClass().getSimpleName());
        }
    }

    /** @return el ACK si es válido y dirigido a este servicio; si no, {@code null}. */
    private Ack parse(Message message) {
        JsonNode node;
        try {
            node = objectMapper.readTree(message.getBody());
        } catch (IOException | RuntimeException exception) {
            log.warn("Auditoría: se descarta un ACK que no es JSON válido.");
            return null;
        }
        String service = text(node, "service");
        String correlationId = text(node, "correlationId");
        String eventType = text(node, "eventType");
        if (!AuditEvents.SERVICE.equals(service)) {
            log.warn("Auditoría: se descarta un ACK dirigido a otro servicio o sin servicio.");
            return null;
        }
        if (!AuditEvents.STARTED.equals(eventType) && !AuditEvents.CLOSED.equals(eventType)) {
            log.warn("Auditoría: se descarta un ACK con un tipo de evento desconocido.");
            return null;
        }
        if (correlationId == null || correlationId.isBlank() || correlationId.length() > MAX_CORRELATION_ID_LENGTH) {
            log.warn("Auditoría: se descarta un ACK sin correlationId válido.");
            return null;
        }
        return new Ack(correlationId, eventType);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
