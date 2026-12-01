package com.ticketera.eventos.service;

import com.ticketera.eventos.domain.Outbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;


@Component
public class OutboxDeliveryScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(OutboxDeliveryScheduler.class);

    private final OutboxDeliveryService deliveryService;
    private final RabbitTemplate rabbitTemplate;
    private final String exchange;
    private final String deadLetterExchange;
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();

    public OutboxDeliveryScheduler(
            OutboxDeliveryService deliveryService,
            RabbitTemplate publicationRabbitTemplate,
            @Value("${events.amqp.exchange}") String exchange,
            @Value("${events.amqp.dead-letter-exchange}") String deadLetterExchange) {
        this.deliveryService = deliveryService;
        this.rabbitTemplate = publicationRabbitTemplate;
        this.exchange = exchange;
        this.deadLetterExchange = deadLetterExchange;
        this.rabbitTemplate.setMandatory(true);
    }

    @Scheduled(fixedDelayString = "${events.outbox.poll-interval:1000}")
    public void deliverPendingMessages() {
        for (Outbox outbox : deliveryService.findPending()) {
            send(outbox);
        }
    }

    private void send(Outbox outbox) {
        UUID messageId = outbox.getId();
        if (!inFlight.add(messageId)) {
            return;
        }

        CorrelationData correlationData = new CorrelationData(messageId.toString());
        try {
            rabbitTemplate.convertAndSend(
                    "publication.dlq".equals(outbox.getMessageType()) ? deadLetterExchange : exchange,
                    outbox.getRoutingKey(),
                    outbox.getMessagePayload(),
                    message -> {
                        message.getMessageProperties().setContentType(MessageProperties.CONTENT_TYPE_JSON);
                        return message;
                    },
                    correlationData);
            correlationData.getFuture().whenComplete((confirm, failure) -> {
                try {
                    if (failure != null) {
                        LOGGER.warn("No se confirmó el mensaje de outbox {}: {}", messageId, failure.getMessage());
                    } else if (confirm == null || !confirm.isAck()) {
                        LOGGER.warn("RabbitMQ rechazó el mensaje de outbox {}.", messageId);
                    } else if (correlationData.getReturned() != null) {
                        LOGGER.warn(
                                "RabbitMQ devolvió el mensaje de outbox {} por falta de ruta.",
                                messageId);
                    } else {
                        try {
                            deliveryService.markPublished(messageId);
                        } catch (RuntimeException e) {
                            LOGGER.error("No se pudo marcar como publicado el mensaje de outbox {}.", messageId, e);
                        }
                    }
                } finally {
                    inFlight.remove(messageId);
                }
            });
        } catch (RuntimeException e) {
            inFlight.remove(messageId);
            LOGGER.warn("No se pudo enviar el mensaje de outbox {}; permanecerá pendiente.", messageId, e);
        }
    }
}
