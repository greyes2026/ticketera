package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.ticketera.ventas.dto.EventPublished;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventPublishedListenerTest {

    @Mock
    private EventPublishedService eventPublishedService;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private Channel channel;

    @InjectMocks
    private EventPublishedListener listener;

    @Test
    void processesValidMessageAndAcknowledges() throws Exception {
        EventPublished eventPublished = new EventPublished();
        eventPublished.setEventId("evt-test-001");
        eventPublished.setConfigurationVersion(1);
        eventPublished.setActivationAttemptId("attempt-001");
        eventPublished.setCorrelationId("correlation-001");
        eventPublished.setActivationRetryNumber(0);

        Message message = new Message("{}".getBytes(), new MessageProperties());
        message.getMessageProperties().setDeliveryTag(1L);

        when(objectMapper.readValue(message.getBody(), EventPublished.class))
                .thenReturn(eventPublished);

        listener.handle(message, channel);

        verify(eventPublishedService).process(eventPublished);
        verify(channel).basicAck(1L, false);
        verify(channel, never()).basicReject(anyLong(), anyBoolean());
    }

    @Test
    void rejectsInvalidJsonWithoutRequeue() throws Exception {
        Message message = new Message("{invalid}".getBytes(), new MessageProperties());
        message.getMessageProperties().setDeliveryTag(2L);

        when(objectMapper.readValue(message.getBody(), EventPublished.class))
                .thenThrow(new IOException("Invalid JSON"));

        listener.handle(message, channel);

        verify(channel).basicReject(2L, false);
        verify(eventPublishedService, never()).process(any());
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void rejectsMessageWithoutRequiredFieldsWithoutRequeue() throws Exception {
        EventPublished eventPublished = new EventPublished();
        eventPublished.setEventId("evt-test-001");
        eventPublished.setConfigurationVersion(null);

        Message message = new Message("{}".getBytes(), new MessageProperties());
        message.getMessageProperties().setDeliveryTag(3L);

        when(objectMapper.readValue(message.getBody(), EventPublished.class))
                .thenReturn(eventPublished);

        listener.handle(message, channel);

        verify(channel).basicReject(3L, false);
        verify(eventPublishedService, never()).process(any());
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void propagatesProcessingErrorWithoutAcknowledging() throws Exception {
        EventPublished eventPublished = new EventPublished();
        eventPublished.setEventId("evt-test-001");
        eventPublished.setConfigurationVersion(1);
        eventPublished.setActivationAttemptId("attempt-001");
        eventPublished.setCorrelationId("correlation-001");
        eventPublished.setActivationRetryNumber(0);

        Message message = new Message("{}".getBytes(), new MessageProperties());
        message.getMessageProperties().setDeliveryTag(4L);

        when(objectMapper.readValue(message.getBody(), EventPublished.class))
                .thenReturn(eventPublished);
        doThrow(new RuntimeException("Database connection lost"))
                .when(eventPublishedService).process(eventPublished);

        assertThrows(IOException.class, () -> listener.handle(message, channel));

        verify(eventPublishedService).process(eventPublished);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        verify(channel, never()).basicReject(anyLong(), anyBoolean());
    }
}
