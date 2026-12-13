package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Publica el ACK de aplicación de Bitácora ({@code service}, {@code correlationId}, {@code eventType}) en
 * {@code ticketera.audit.ack}, con routing key igual a {@code service} (contratos-v2.md, sección 3). Se considera
 * entregado solo si el broker lo confirma y no lo devuelve por falta de ruta. No reintenta: si el ACK se pierde,
 * el emisor reenvía el evento y el duplicado genera otro ACK.
 */
@Component
public class AuditAckPublisher {

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final Duration confirmTimeout;

    public AuditAckPublisher(RabbitTemplate rabbitTemplate, ObjectMapper objectMapper,
                             @Value("${audit.consumer.ack-confirm-timeout:5s}") Duration confirmTimeout) {
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.confirmTimeout = confirmTimeout;
    }

    /** @return {@code true} solo si el broker confirmó el ACK y lo enrutó a una cola. */
    public boolean publish(String service, String correlationId, String eventType) {
        try {
            Map<String, String> ack = new LinkedHashMap<>();
            ack.put("service", service);
            ack.put("correlationId", correlationId);
            ack.put("eventType", eventType);
            Message message = MessageBuilder.withBody(objectMapper.writeValueAsBytes(ack))
                    .setContentType("application/json")
                    .setContentEncoding(StandardCharsets.UTF_8.name())
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .build();
            CorrelationData correlation = new CorrelationData("ack:" + service + ":" + correlationId + ":" + eventType);
            rabbitTemplate.send(AuditTopologyConfig.ACK_EXCHANGE, service, message, correlation);
            CorrelationData.Confirm confirm = correlation.getFuture()
                    .get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
            return confirm.isAck() && correlation.getReturned() == null;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception exception) {
            return false;
        }
    }
}
