package com.ticketera.ventas.service;

import com.ticketera.ventas.domain.Outbox;
import com.ticketera.ventas.persistence.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxDeliveryServiceTest {

    @Mock
    private OutboxRepository outboxRepository;

    @Mock
    private RabbitTemplate rabbitTemplate;

    @InjectMocks
    private OutboxDeliveryService outboxService;

    @Test
    void testPollAndDeliverWithNoMessages() {
        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(Collections.emptyList());

        outboxService.pollAndDeliver();

        verify(outboxRepository, times(1)).findByPublishedFalseOrderByCreatedAtAsc();
        verify(rabbitTemplate, never()).convertAndSend(anyString(), anyString(), anyString());
    }

    @Test
    void testPollAndDeliverWithUnpublishedMessage() {
        UUID messageId = UUID.randomUUID();
        Outbox outboxEntry = new Outbox();
        outboxEntry.setId(messageId);
        outboxEntry.setEventId(UUID.randomUUID().toString());
        outboxEntry.setCorrelationId(UUID.randomUUID().toString());
        outboxEntry.setMessageType("InitializationResult");
        outboxEntry.setRoutingKey("inventory.initialization.result");
        outboxEntry.setMessagePayload("{\"status\":\"SUCCESS\"}");
        outboxEntry.setPublished(false);

        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(outboxEntry));

        // Create a future that will be returned by getFuture() on CorrelationData
        CompletableFuture<CorrelationData.Confirm> future = new CompletableFuture<>();
        future.complete(new CorrelationData.Confirm(true, null));

        // Setup the mock to capture and configure CorrelationData
        doAnswer(invocation -> {
            CorrelationData corr = invocation.getArgument(4);
            ReflectionTestUtils.setField(corr, "future", future);
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq("ticketera.publication"),
                eq("inventory.initialization.result"),
                anyString(),
                any(org.springframework.amqp.core.MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        when(outboxRepository.save(any(Outbox.class)))
                .thenReturn(outboxEntry);

        outboxService.pollAndDeliver();

        verify(rabbitTemplate, times(1))
                .convertAndSend(
                        eq("ticketera.publication"),
                        eq("inventory.initialization.result"),
                        anyString(),
                        any(org.springframework.amqp.core.MessagePostProcessor.class),
                        any(CorrelationData.class)
                );
    }

    @Test
    void testPublisherAckWithoutReturnMarksPublished() {
        UUID messageId = UUID.randomUUID();
        Outbox outboxEntry = new Outbox();
        outboxEntry.setId(messageId);
        outboxEntry.setEventId(UUID.randomUUID().toString());
        outboxEntry.setRoutingKey("inventory.initialization.result");
        outboxEntry.setMessagePayload("{\"status\":\"SUCCESS\"}");
        outboxEntry.setPublished(false);

        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(outboxEntry));

        // Create a future that returns ACK=true
        CompletableFuture<CorrelationData.Confirm> future = new CompletableFuture<>();
        future.complete(new CorrelationData.Confirm(true, null));

        doAnswer(invocation -> {
            CorrelationData corr = invocation.getArgument(4);
            ReflectionTestUtils.setField(corr, "future", future);
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), anyString(),
                any(org.springframework.amqp.core.MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        when(outboxRepository.save(any(Outbox.class)))
                .thenReturn(outboxEntry);

        outboxService.pollAndDeliver();

        // Verify that message was saved with published=true
        ArgumentCaptor<Outbox> captor = ArgumentCaptor.forClass(Outbox.class);
        verify(outboxRepository, times(1)).save(captor.capture());
        Outbox saved = captor.getValue();
        assertTrue(saved.getPublished());
        assertNotNull(saved.getPublishedAt());
    }

    @Test
    void testPublisherNackKeepsMessagePending() {
        UUID messageId = UUID.randomUUID();
        Outbox outboxEntry = new Outbox();
        outboxEntry.setId(messageId);
        outboxEntry.setEventId(UUID.randomUUID().toString());
        outboxEntry.setRoutingKey("inventory.initialization.result");
        outboxEntry.setMessagePayload("{\"status\":\"NACK\"}");
        outboxEntry.setPublished(false);

        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(outboxEntry));

        // Create a future that returns ACK=false (NACK)
        CompletableFuture<CorrelationData.Confirm> future = new CompletableFuture<>();
        future.complete(new CorrelationData.Confirm(false, "NACK from broker"));

        doAnswer(invocation -> {
            CorrelationData corr = invocation.getArgument(4);
            ReflectionTestUtils.setField(corr, "future", future);
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), anyString(),
                any(org.springframework.amqp.core.MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        outboxService.pollAndDeliver();

        // Message should NOT be saved with published=true
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void testPublisherReturnedMessageKeepsPending() {
        UUID messageId = UUID.randomUUID();
        Outbox outboxEntry = new Outbox();
        outboxEntry.setId(messageId);
        outboxEntry.setEventId(UUID.randomUUID().toString());
        outboxEntry.setRoutingKey("inventory.initialization.result");
        outboxEntry.setMessagePayload("{\"status\":\"RETURNED\"}");
        outboxEntry.setPublished(false);

        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(outboxEntry));

        // Create a future that returns ACK=true but message was returned
        CompletableFuture<CorrelationData.Confirm> future = new CompletableFuture<>();
        future.complete(new CorrelationData.Confirm(true, null));

        doAnswer(invocation -> {
            CorrelationData corr = invocation.getArgument(4);
            ReflectionTestUtils.setField(corr, "future", future);
            
            // Set the returned message to simulate a returned event
            org.springframework.amqp.core.ReturnedMessage returned = 
                    new org.springframework.amqp.core.ReturnedMessage(
                            new org.springframework.amqp.core.Message("test".getBytes()),
                            312, "NO_ROUTE", "ticketera.publication", "invalid.key");
            corr.setReturned(returned);
            
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), anyString(),
                any(org.springframework.amqp.core.MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        outboxService.pollAndDeliver();

        // Message should NOT be saved with published=true because it was returned
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void testPublisherTimeoutKeepsPending() {
        UUID messageId = UUID.randomUUID();
        Outbox outboxEntry = new Outbox();
        outboxEntry.setId(messageId);
        outboxEntry.setEventId(UUID.randomUUID().toString());
        outboxEntry.setRoutingKey("inventory.initialization.result");
        outboxEntry.setMessagePayload("{\"status\":\"TIMEOUT\"}");
        outboxEntry.setPublished(false);

        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(outboxEntry));

        // Create a future that times out
        CompletableFuture<CorrelationData.Confirm> future = new CompletableFuture<>();
        
        doAnswer(invocation -> {
            CorrelationData corr = invocation.getArgument(4);
            ReflectionTestUtils.setField(corr, "future", future);
            // Don't complete the future - it will timeout
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), anyString(),
                any(org.springframework.amqp.core.MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        // Set a short timeout for the test
        ReflectionTestUtils.setField(outboxService, "publishTimeoutMs", 100L);

        outboxService.pollAndDeliver();

        // Message should NOT be saved
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void testPublisherExceptionKeepsPending() {
        UUID messageId = UUID.randomUUID();
        Outbox outboxEntry = new Outbox();
        outboxEntry.setId(messageId);
        outboxEntry.setEventId(UUID.randomUUID().toString());
        outboxEntry.setRoutingKey("inventory.initialization.result");
        outboxEntry.setMessagePayload("{\"status\":\"EXCEPTION\"}");
        outboxEntry.setPublished(false);

        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(outboxEntry));

        // Make convertAndSend throw exception
        doThrow(new RuntimeException("Connection error"))
                .when(rabbitTemplate).convertAndSend(
                        anyString(), anyString(), anyString(),
                        any(org.springframework.amqp.core.MessagePostProcessor.class),
                        any(CorrelationData.class)
                );

        outboxService.pollAndDeliver();

        // Message should NOT be saved
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void testPersistenceFailureAfterAckDoesNotAssumeMissing() {
        UUID messageId = UUID.randomUUID();
        Outbox outboxEntry = new Outbox();
        outboxEntry.setId(messageId);
        outboxEntry.setEventId(UUID.randomUUID().toString());
        outboxEntry.setRoutingKey("inventory.initialization.result");
        outboxEntry.setMessagePayload("{\"status\":\"PERSISTENCE_ERROR\"}");
        outboxEntry.setPublished(false);

        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(outboxEntry));

        // Create a future that returns ACK=true
        CompletableFuture<CorrelationData.Confirm> future = new CompletableFuture<>();
        future.complete(new CorrelationData.Confirm(true, null));

        doAnswer(invocation -> {
            CorrelationData corr = invocation.getArgument(4);
            ReflectionTestUtils.setField(corr, "future", future);
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), anyString(),
                any(org.springframework.amqp.core.MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        // Make save() throw exception after ACK
        when(outboxRepository.save(any()))
                .thenThrow(new RuntimeException("Database error"));

        outboxService.pollAndDeliver();

        // Should attempt to save but fail - message will be retried on next poll
        verify(outboxRepository, times(1)).save(any());
        
        // On next poll, same message would be attempted again
        // This handles the edge case where broker ACK'd but DB failed
    }

    @Test
    void testMultipleMessagesIndependentConfirmation() {
        UUID messageId1 = UUID.randomUUID();
        UUID messageId2 = UUID.randomUUID();

        Outbox outbox1 = new Outbox();
        outbox1.setId(messageId1);
        outbox1.setEventId("event1");
        outbox1.setRoutingKey("inventory.initialization.result");
        outbox1.setMessagePayload("{\"eventId\":\"event1\"}");
        outbox1.setPublished(false);

        Outbox outbox2 = new Outbox();
        outbox2.setId(messageId2);
        outbox2.setEventId("event2");
        outbox2.setRoutingKey("inventory.initialization.result");
        outbox2.setMessagePayload("{\"eventId\":\"event2\"}");
        outbox2.setPublished(false);

        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(outbox1, outbox2));

        // Message 1 gets ACK but is returned - should NOT be published
        CompletableFuture<CorrelationData.Confirm> future1 = new CompletableFuture<>();
        future1.complete(new CorrelationData.Confirm(true, null));

        // Message 2 gets ACK and is not returned - should be published
        CompletableFuture<CorrelationData.Confirm> future2 = new CompletableFuture<>();
        future2.complete(new CorrelationData.Confirm(true, null));

        doAnswer(invocation -> {
            CorrelationData corr = invocation.getArgument(4);
            if (corr.getId().equals(messageId1.toString())) {
                ReflectionTestUtils.setField(corr, "future", future1);
                // Mark as returned
                org.springframework.amqp.core.ReturnedMessage returned = 
                        new org.springframework.amqp.core.ReturnedMessage(
                                new org.springframework.amqp.core.Message("test".getBytes()),
                                312, "NO_ROUTE", "ticketera.publication", "key1");
                corr.setReturned(returned);
            } else {
                ReflectionTestUtils.setField(corr, "future", future2);
            }
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), anyString(),
                any(org.springframework.amqp.core.MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        when(outboxRepository.save(any()))
                .thenReturn(outbox2);

        outboxService.pollAndDeliver();

        // Only message 2 should be saved with published=true
        ArgumentCaptor<Outbox> captor = ArgumentCaptor.forClass(Outbox.class);
        verify(outboxRepository, times(1)).save(captor.capture());
        
        Outbox saved = captor.getValue();
        assertEquals(messageId2, saved.getId());
        assertTrue(saved.getPublished());
    }

    @Test
    void testCorrelationDataLinksBrokerConfirmToMessage() {
        UUID messageId = UUID.randomUUID();
        Outbox outboxEntry = new Outbox();
        outboxEntry.setId(messageId);
        outboxEntry.setEventId(UUID.randomUUID().toString());
        outboxEntry.setRoutingKey("inventory.initialization.result");
        outboxEntry.setMessagePayload("{\"status\":\"CORRELATION_TEST\"}");
        outboxEntry.setPublished(false);

        when(outboxRepository.findByPublishedFalseOrderByCreatedAtAsc())
                .thenReturn(List.of(outboxEntry));

        CompletableFuture<CorrelationData.Confirm> future = new CompletableFuture<>();
        future.complete(new CorrelationData.Confirm(true, null));

        // Capture the CorrelationData passed to convertAndSend
        ArgumentCaptor<CorrelationData> correlationCaptor = ArgumentCaptor.forClass(CorrelationData.class);

        doAnswer(invocation -> {
            CorrelationData corr = invocation.getArgument(4);
            ReflectionTestUtils.setField(corr, "future", future);
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), anyString(),
                any(org.springframework.amqp.core.MessagePostProcessor.class),
                correlationCaptor.capture()
        );

        when(outboxRepository.save(any())).thenReturn(outboxEntry);

        outboxService.pollAndDeliver();

        // Verify correlation data was created with correct message ID
        CorrelationData captured = correlationCaptor.getValue();
        assertNotNull(captured);
        assertEquals(messageId.toString(), captured.getId());
    }
}


