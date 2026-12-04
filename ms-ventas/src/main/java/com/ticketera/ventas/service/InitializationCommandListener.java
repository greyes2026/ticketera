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
        InitializationCommand command = null;
        
        try {
            // Deserialize message
            try {
                command = objectMapper.readValue(message.getBody(), InitializationCommand.class);
            } catch (Exception e) {
                logger.warn("Invalid JSON in message: {}", e.getMessage());
                channel.basicReject(message.getMessageProperties().getDeliveryTag(), false);
                return;
            }

            logger.debug("Received initialization command: eventId={}, version={}, attemptId={}, retryNumber={}",
                    command.eventId(), command.configurationVersion(), command.attemptId(), command.retryNumber());

            // Process the command. Result contains status (SUCCESS, REJECTED, TECHNICAL_ERROR)
            var result = inventoryService.process(command);
            
            logger.debug("Command processed successfully: eventId={}, version={}, status={}",
                    command.eventId(), command.configurationVersion(), result.status());
            
            // Confirm the message: persistence and outbox have already occurred
            channel.basicAck(message.getMessageProperties().getDeliveryTag(), false);

        } catch (IOException e) {
            logger.error("IOException while handling message: {}", e.getMessage(), e);
            // Cannot acknowledge, let AMQP retry mechanism handle redelivery
            throw e;
        } catch (Exception e) {
            logger.error("Unexpected error in listener: {}", e.getMessage(), e);
            // For any unhandled exception, reject without requeue to avoid infinite loops
            // The service should handle all business logic internally
            try {
                channel.basicReject(message.getMessageProperties().getDeliveryTag(), false);
            } catch (IOException rejectError) {
                logger.error("Failed to reject message", rejectError);
                throw rejectError;
            }
        }
    }
}
