package com.ticketera.eventos.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.ticketera.eventos.dto.InitializationResult;
import com.ticketera.eventos.exception.InvalidInitializationResultException;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.dao.DataAccessResourceFailureException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class InitializationResultListenerTest {

    private final EventPublicationService publicationService = mock(EventPublicationService.class);
    private final Channel channel = mock(Channel.class);
    private final InitializationResultListener listener =
            new InitializationResultListener(publicationService, new ObjectMapper());

    @Test
    void acknowledgesOnlyAfterResultProcessingReturns() throws Exception {
        Message message = message("""
                {
                  "eventId": "evt-1",
                  "configurationVersion": 1,
                  "attemptId": "att-1",
                  "correlationId": "pub-1",
                  "retryNumber": 0,
                  "status": "SUCCESS"
                }
                """);

        listener.handle(message, channel);

        verify(channel).basicAck(42L, false);
        verify(channel, never()).basicReject(anyLong(), anyBoolean());
        verify(publicationService).processResult(any(InitializationResult.class));
        var order = inOrder(publicationService, channel);
        order.verify(publicationService).processResult(any(InitializationResult.class));
        order.verify(channel).basicAck(42L, false);
    }

    @Test
    void rejectsMalformedPayloadWithoutRequeue() throws Exception {
        listener.handle(message("{"), channel);

        verify(channel).basicReject(42L, false);
        verifyNoInteractions(publicationService);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void rejectsPermanentValidationFailureWithoutRequeue() throws Exception {
        doThrow(new InvalidInitializationResultException("invalid result"))
                .when(publicationService).processResult(any(InitializationResult.class));

        listener.handle(message("{}"), channel);

        verify(channel).basicReject(42L, false);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void letsInfrastructureFailureReachConfiguredRetryHandling() throws Exception {
        doThrow(new DataAccessResourceFailureException("database unavailable"))
                .when(publicationService).processResult(any(InitializationResult.class));

        assertThrows(DataAccessResourceFailureException.class,
                () -> listener.handle(message("""
                        {
                          "eventId": "evt-1",
                          "configurationVersion": 1,
                          "attemptId": "att-1",
                          "correlationId": "pub-1",
                          "retryNumber": 0,
                          "status": "SUCCESS"
                        }
                        """), channel));

        verifyNoInteractions(channel);
    }

    @Test
    void listenerUsesManualAcknowledgement() throws NoSuchMethodException {
        RabbitListener annotation = InitializationResultListener.class
                .getMethod("handle", Message.class, Channel.class)
                .getAnnotation(RabbitListener.class);

        org.junit.jupiter.api.Assertions.assertEquals("MANUAL", annotation.ackMode());
    }

    private Message message(String body) {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(42L);
        return new Message(body.getBytes(StandardCharsets.UTF_8), properties);
    }
}
