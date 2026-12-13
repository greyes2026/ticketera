package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.ticketera.ventas.dto.InitializationCommand;
import com.ticketera.ventas.dto.InitializationResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InitializationCommandListenerTest {

    @Mock
    private InventoryInitializationService inventoryService;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private Channel channel;

    @InjectMocks
    private InitializationCommandListener listener;

    @Test
    void testListenerProcessesValidMessageAndAcknowledges() throws Exception {
        String eventId = UUID.randomUUID().toString();
        InitializationCommand.ZoneData zone = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", Collections.emptyList(), 50
        );
        InitializationCommand.EventData eventData = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command = new InitializationCommand(
                eventId, 1, UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0,
                eventData, List.of(zone)
        );

        Message message = new Message("{}".getBytes(), new MessageProperties());
        message.getMessageProperties().setDeliveryTag(1L);

        InitializationResult successResult = new InitializationResult(
                eventId, 1, command.attemptId(), command.correlationId(), 0,
                "SUCCESS", null, null
        );

        when(objectMapper.readValue("{}".getBytes(), InitializationCommand.class))
                .thenReturn(command);
        when(inventoryService.process(command))
                .thenReturn(successResult);

        listener.handle(message, channel);

        verify(inventoryService, times(1)).process(command);
        verify(channel, times(1)).basicAck(1L, false);
    }

    @Test
    void testListenerRejectsInvalidJsonWithoutRequeue() throws Exception {
        Message message = new Message("{invalid}".getBytes(), new MessageProperties());
        message.getMessageProperties().setDeliveryTag(2L);

        when(objectMapper.readValue("{invalid}".getBytes(), InitializationCommand.class))
                .thenThrow(new IOException("Invalid JSON"));

        listener.handle(message, channel);

        verify(channel, times(1)).basicReject(2L, false);
        verify(inventoryService, never()).process(any());
    }

    @Test
    void testListenerProcessesRejectionAndAcknowledges() throws Exception {
        String eventId = UUID.randomUUID().toString();
        InitializationCommand.ZoneData zone = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", Collections.emptyList(), 50
        );
        InitializationCommand.EventData eventData = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command = new InitializationCommand(
                eventId, 1, UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0,
                eventData, List.of(zone)
        );

        Message message = new Message("{}".getBytes(), new MessageProperties());
        message.getMessageProperties().setDeliveryTag(3L);

        InitializationResult rejectionResult = new InitializationResult(
                eventId, 1, command.attemptId(), command.correlationId(), 0,
                "REJECTED", "INVALID_CONFIGURATION", "Lista de zonas vacía"
        );

        when(objectMapper.readValue("{}".getBytes(), InitializationCommand.class))
                .thenReturn(command);
        when(inventoryService.process(command))
                .thenReturn(rejectionResult);

        listener.handle(message, channel);

        verify(inventoryService, times(1)).process(command);
        verify(channel, times(1)).basicAck(3L, false);
    }

    @Test
    void testListenerProcessesTechnicalErrorAndAcknowledges() throws Exception {
        String eventId = UUID.randomUUID().toString();
        InitializationCommand.ZoneData zone = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", Collections.emptyList(), 50
        );
        InitializationCommand.EventData eventData = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command = new InitializationCommand(
                eventId, 1, UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0,
                eventData, List.of(zone)
        );

        Message message = new Message("{}".getBytes(), new MessageProperties());
        message.getMessageProperties().setDeliveryTag(4L);

        InitializationResult errorResult = new InitializationResult(
                eventId, 1, command.attemptId(), command.correlationId(), 0,
                "TECHNICAL_ERROR", "PROCESSING_ERROR", "Database error"
        );

        when(objectMapper.readValue("{}".getBytes(), InitializationCommand.class))
                .thenReturn(command);
        when(inventoryService.process(command))
                .thenReturn(errorResult);

        listener.handle(message, channel);

        verify(inventoryService, times(1)).process(command);
        verify(channel, times(1)).basicAck(4L, false);
    }

    @Test
    void testProcessingExceptionPropagatesWithoutAckOrReject() throws Exception {
        InitializationCommand command = new InitializationCommand(
                UUID.randomUUID().toString(), 1, UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0,
                new InitializationCommand.EventData("Event Name", "2026-01-01T10:00:00Z", "Location"),
                List.of());

        Message message = new Message("{}".getBytes(), new MessageProperties());
        message.getMessageProperties().setDeliveryTag(5L);

        when(objectMapper.readValue("{}".getBytes(), InitializationCommand.class))
                .thenReturn(command);
        when(inventoryService.process(command))
                .thenThrow(new RuntimeException("Failed to persist technical error result"));

        assertThrows(RuntimeException.class, () -> listener.handle(message, channel));

        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        verify(channel, never()).basicReject(anyLong(), anyBoolean());
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }
}
