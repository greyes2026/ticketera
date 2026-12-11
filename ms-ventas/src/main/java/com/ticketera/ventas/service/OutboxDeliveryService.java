package com.ticketera.ventas.service;

import com.ticketera.ventas.domain.Outbox;
import com.ticketera.ventas.persistence.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class OutboxDeliveryService {
    private static final Logger logger = LoggerFactory.getLogger(OutboxDeliveryService.class);

    private final OutboxRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;
    
    private final String exchange;

    @Value("${ventas.outbox.publish-timeout-ms:5000}")
    private long publishTimeoutMs;

    public OutboxDeliveryService(
            OutboxRepository outboxRepository,
            RabbitTemplate rabbitTemplate,
            @Value("${ventas.amqp.exchange:ticketera.publication}") String exchange) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.exchange = exchange;
    }

    @Transactional
    @Scheduled(fixedDelayString = "${ventas.outbox.scheduler.fixed-delay:5000}")
    public void pollAndDeliver() {
        try {
            List<Outbox> pendingMessages = outboxRepository.findByPublishedFalseOrderByCreatedAtAsc();
            logger.debug("Polling outbox: found {} pending messages", pendingMessages.size());

            for (Outbox message : pendingMessages) {
                sendMessage(message);
            }
        } catch (Exception e) {
            logger.error("Error polling outbox: {}", e.getMessage(), e);
        }
    }

    private void sendMessage(Outbox message) {
        try {
            logger.debug("Sending outbox message: id={}, routingKey={}", message.getId(), message.getRoutingKey());

            CorrelationData correlationData = new CorrelationData(message.getId().toString());

            rabbitTemplate.convertAndSend(
                    exchange,
                    message.getRoutingKey(),
                    message.getMessagePayload(),
                    msg -> {
                        msg.getMessageProperties().setCorrelationId(message.getId().toString());
                        return msg;
                    },
                    correlationData
            );

            // Wait for publisher confirm with timeout
            CorrelationData.Confirm confirm = correlationData.getFuture()
                    .get(publishTimeoutMs, TimeUnit.MILLISECONDS);

            // Check if message was ACK'd and not returned
            boolean isAck = confirm.isAck();
            boolean wasReturned = correlationData.getReturned() != null;

            if (isAck && !wasReturned) {
                // Success: mark as published
                markAsPublished(message);
                logger.debug("Message published successfully: id={}", message.getId());
            } else if (!isAck) {
                logger.warn("Message NACK'd by broker (will retry): id={}", message.getId());
            } else if (wasReturned) {
                logger.warn("Message returned by broker - no route (will retry): id={}, reason={}",
                        message.getId(), correlationData.getReturned().getReplyText());
            }

        } catch (java.util.concurrent.TimeoutException e) {
            logger.warn("Timeout waiting for publisher confirm (will retry): id={}, timeout={}ms",
                    message.getId(), publishTimeoutMs);
        } catch (Exception e) {
            logger.warn("Failed to send outbox message (will retry): id={}, error={}",
                    message.getId(), e.getMessage());
        }
    }

    @Transactional
    private void markAsPublished(Outbox message) {
        try {
            message.setPublished(true);
            message.setPublishedAt(OffsetDateTime.now());
            outboxRepository.save(message);
            logger.debug("Outbox message marked as published: id={}", message.getId());
        } catch (Exception e) {
            logger.error("Failed to persist published flag for message id={}: {} - will retry on next poll",
                    message.getId(), e.getMessage());
            // Don't rethrow; allow retry on next scheduled execution
            // Note: message may have been published to broker but not persisted as such
            // This risk is acceptable for MVP; production should implement idempotent consumer
        }
    }
}


