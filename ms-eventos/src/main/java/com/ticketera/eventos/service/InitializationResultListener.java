package com.ticketera.eventos.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.ticketera.eventos.dto.InitializationResult;
import com.ticketera.eventos.exception.InvalidInitializationResultException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class InitializationResultListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(InitializationResultListener.class);

    private final EventPublicationService publicationService;
    private final ObjectMapper objectMapper;

    public InitializationResultListener(
            EventPublicationService publicationService,
            ObjectMapper objectMapper) {
        this.publicationService = publicationService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(
            queues = "${events.amqp.initialization-result-queue}",
            ackMode = "MANUAL")
    public void handle(Message message, Channel channel) throws IOException {
        InitializationResult result;
        try {
            result = objectMapper.readValue(message.getBody(), InitializationResult.class);
        } catch (IOException e) {
            rejectInvalidMessage(message, channel);
            return;
        }

        try {
            publicationService.processResult(result);
        } catch (InvalidInitializationResultException e) {
            rejectInvalidMessage(message, channel);
            return;
        }

        channel.basicAck(message.getMessageProperties().getDeliveryTag(), false);
    }

    private void rejectInvalidMessage(Message message, Channel channel) throws IOException {
        LOGGER.warn("Se rechaza un resultado de inicialización inválido sin reencolarlo.");
        channel.basicReject(message.getMessageProperties().getDeliveryTag(), false);
    }
}
