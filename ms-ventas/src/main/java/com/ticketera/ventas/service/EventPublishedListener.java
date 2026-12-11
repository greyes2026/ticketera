package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.dto.EventPublished;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class EventPublishedListener {

    private static final Logger logger = LoggerFactory.getLogger(EventPublishedListener.class);

    private final EventPublishedService eventPublishedService;
    private final ObjectMapper objectMapper;

    public EventPublishedListener(
            EventPublishedService eventPublishedService,
            ObjectMapper objectMapper) {
        this.eventPublishedService = eventPublishedService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(
            queues = "${ventas.amqp.event-published-queue:sales.event.published}",
            ackMode = "MANUAL")
    public void handle(Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();

        EventPublished eventPublished;

        try {
            eventPublished = objectMapper.readValue(message.getBody(), EventPublished.class);

            if (eventPublished.getEventId() == null
                    || eventPublished.getEventId().isBlank()
                    || eventPublished.getConfigurationVersion() == null
                    || eventPublished.getConfigurationVersion() <= 0
                    || eventPublished.getActivationAttemptId() == null
                    || eventPublished.getActivationAttemptId().isBlank()
                    || eventPublished.getCorrelationId() == null
                    || eventPublished.getCorrelationId().isBlank()
                    || eventPublished.getActivationRetryNumber() == null
                    || eventPublished.getActivationRetryNumber() < 0) {
                throw new IllegalArgumentException("Invalid event.published message");
            }
        } catch (Exception e) {
            logger.warn("Invalid event.published message: {}", e.getMessage());
            channel.basicReject(deliveryTag, false);
            return;
        }

        try {
            eventPublishedService.process(eventPublished);
            channel.basicAck(deliveryTag, false);

            logger.info("event.published processed: eventId={}, version={}",
                    eventPublished.getEventId(), eventPublished.getConfigurationVersion());

        } catch (Exception e) {
            logger.error("Failed to process event.published: eventId={}, version={}",
                    eventPublished.getEventId(), eventPublished.getConfigurationVersion(), e);
            throw new IOException("Failed to process event.published", e);
        }
    }
}
