package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.dto.InitializationCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import com.rabbitmq.client.Channel;

import java.io.IOException;

@Component
public class InitializationCommandListener {
    private static final Logger logger = LoggerFactory.getLogger(InitializationCommandListener.class);

    private final InventoryInitializationService inventoryService;
    private final ObjectMapper objectMapper;

    public InitializationCommandListener(
            InventoryInitializationService inventoryService,
            ObjectMapper objectMapper) {
        this.inventoryService = inventoryService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(
            queues = "${ventas.amqp.initialization-command-queue:sales.inventory.initialize}",
            ackMode = "MANUAL")
    public void handle(Message message, Channel channel) throws IOException {
        InitializationCommand command;
        try {
            command = objectMapper.readValue(message.getBody(), InitializationCommand.class);
        } catch (Exception e) {
            logger.warn("Invalid JSON in message: {}", e.getMessage());
            channel.basicReject(message.getMessageProperties().getDeliveryTag(), false);
            return;
        }

        logger.debug("Received initialization command: eventId={}, version={}, attemptId={}, retryNumber={}",
                command.eventId(), command.configurationVersion(), command.attemptId(), command.retryNumber());

        // SUCCESS, REJECTED and TECHNICAL_ERROR are results already persisted by the service.
        // Any exception propagates to the container, which applies the configured retry policy.
        var result = inventoryService.process(command);

        logger.debug("Command processed: eventId={}, version={}, status={}",
                command.eventId(), command.configurationVersion(), result.status());

        channel.basicAck(message.getMessageProperties().getDeliveryTag(), false);
    }
}
