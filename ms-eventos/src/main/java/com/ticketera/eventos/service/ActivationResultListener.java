package com.ticketera.eventos.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.ticketera.eventos.dto.SalesActivationResult;
import com.ticketera.eventos.exception.InvalidInitializationResultException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class ActivationResultListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(ActivationResultListener.class);

    private final EventPublicationService publicationService;
    private final ObjectMapper objectMapper;

    public ActivationResultListener(
            EventPublicationService publicationService,
            ObjectMapper objectMapper) {
        this.publicationService = publicationService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(
            queues = "${events.amqp.activation-result-queue}",
            ackMode = "MANUAL")
    public void handle(Message message, Channel channel) throws IOException {
        SalesActivationResult result;
        try {
            result = objectMapper.readValue(message.getBody(), SalesActivationResult.class);
        } catch (IOException e) {
            rejectInvalidMessage(message, channel);
            return;
        }

        try {
            publicationService.processActivationResult(result);
        } catch (InvalidInitializationResultException e) {
            rejectInvalidMessage(message, channel);
            return;
        }

        channel.basicAck(message.getMessageProperties().getDeliveryTag(), false);
    }

    private void rejectInvalidMessage(Message message, Channel channel) throws IOException {
        LOGGER.warn("Se rechaza un resultado de activación inválido sin reencolarlo.");
        channel.basicReject(message.getMessageProperties().getDeliveryTag(), false);
    }
}
