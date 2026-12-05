package com.ticketera.identidad.audit;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Publicación de un evento de auditoría a RabbitMQ: la usan el respaldo cuando falla la outbox local (4.1) y el
 * retransmisor de la outbox (4.2). Se considera entregado únicamente si el broker lo confirma y no lo devuelve
 * por falta de ruta (contratos-v2.md, "Confirmación de publicaciones RabbitMQ"). No reintenta por sí mismo, y
 * la confirmación no acredita que Bitácora haya persistido el evento.
 */
@Component
public class AuditDirectPublisher {

    /** contratos-v2.md, sección 3, "Topología RabbitMQ — Auditoría". */
    public static final String EXCHANGE = "ticketera.audit";
    public static final String ROUTING_KEY = "audit.event";

    private final RabbitTemplate rabbitTemplate;
    private final Duration confirmTimeout;

    public AuditDirectPublisher(RabbitTemplate rabbitTemplate,
                                @Value("${audit.direct-publish.confirm-timeout:5s}") Duration confirmTimeout) {
        this.rabbitTemplate = rabbitTemplate;
        this.confirmTimeout = confirmTimeout;
    }

    /** @return {@code true} solo si el broker confirmó el mensaje y lo enrutó a una cola. */
    public boolean publish(String correlationId, String eventType, String payload) {
        try {
            Message message = message(payload);
            CorrelationData correlation = correlation(correlationId, eventType);
            rabbitTemplate.send(EXCHANGE, ROUTING_KEY, message, correlation);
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

    /** Mensaje persistente con el evento en JSON; lo comparte el respaldo con plazo. */
    static Message message(String payload) {
        return MessageBuilder.withBody(payload.getBytes(StandardCharsets.UTF_8))
                .setContentType("application/json")
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
    }

    /** Correlación de la confirmación, una por evento; la comparte el respaldo con plazo. */
    static CorrelationData correlation(String correlationId, String eventType) {
        return new CorrelationData(correlationId + ":" + eventType);
    }
}
