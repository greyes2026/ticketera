package com.ticketera.eventos.service;

import com.ticketera.eventos.domain.Outbox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxDeliverySchedulerTest {

    @Mock
    private OutboxDeliveryService deliveryService;
    @Mock
    private RabbitTemplate rabbitTemplate;

    private OutboxDeliveryScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new OutboxDeliveryScheduler(
                deliveryService, rabbitTemplate, "ticketera.publication", "dlx.mvp.events");
    }

    @Test
    void marksOutboxDeliveredOnlyAfterConfirmWithoutReturn() {
        Outbox outbox = outbox("inventory.initialize", "inventory.initialize");
        when(deliveryService.findPending()).thenReturn(List.of(outbox));
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);
            correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        scheduler.deliverPendingMessages();

        verify(deliveryService).markPublished(outbox.getId());
    }

    @Test
    void returnedMessageReleasesItsIdAndAllowsRetry() {
        Outbox outbox = outbox("publication.dlq", "events.dlq");
        when(deliveryService.findPending()).thenReturn(List.of(outbox));
        AtomicInteger sends = new AtomicInteger();
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);
            if (sends.incrementAndGet() == 1) {
                correlationData.setReturned(new ReturnedMessage(
                        new Message(new byte[0], new MessageProperties()),
                        312,
                        "NO_ROUTE",
                        "dlx.mvp.events",
                        "events.dlq"));
            }
            correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        scheduler.deliverPendingMessages();
        scheduler.deliverPendingMessages();

        verify(rabbitTemplate, times(2)).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));
        verify(deliveryService).markPublished(outbox.getId());
    }

    @Test
    void negativeConfirmationReleasesItsIdAndAllowsRetry() {
        Outbox outbox = outbox("inventory.initialize", "inventory.initialize");
        when(deliveryService.findPending()).thenReturn(List.of(outbox));
        AtomicInteger sends = new AtomicInteger();
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);
            boolean accepted = sends.incrementAndGet() > 1;
            correlationData.getFuture().complete(new CorrelationData.Confirm(accepted, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        scheduler.deliverPendingMessages();
        scheduler.deliverPendingMessages();

        verify(rabbitTemplate, times(2)).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));
        verify(deliveryService).markPublished(outbox.getId());
    }

    @Test
    void asynchronousFailureReleasesItsIdAndAllowsRetry() {
        Outbox outbox = outbox("inventory.initialize", "inventory.initialize");
        when(deliveryService.findPending()).thenReturn(List.of(outbox));
        AtomicInteger sends = new AtomicInteger();
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);
            if (sends.incrementAndGet() == 1) {
                correlationData.getFuture().completeExceptionally(new AmqpException("confirm failed"));
            } else {
                correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));
            }
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        scheduler.deliverPendingMessages();
        scheduler.deliverPendingMessages();

        verify(rabbitTemplate, times(2)).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));
        verify(deliveryService).markPublished(outbox.getId());
    }

    @Test
    void sendExceptionReleasesItsIdAndAllowsRetry() {
        Outbox outbox = outbox("inventory.initialize", "inventory.initialize");
        when(deliveryService.findPending()).thenReturn(List.of(outbox));
        AtomicInteger sends = new AtomicInteger();
        doAnswer(invocation -> {
            if (sends.incrementAndGet() == 1) {
                throw new AmqpException("send failed");
            }
            CorrelationData correlationData = invocation.getArgument(4);
            correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        scheduler.deliverPendingMessages();
        scheduler.deliverPendingMessages();

        verify(rabbitTemplate, times(2)).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));
        verify(deliveryService).markPublished(outbox.getId());
    }

    @Test
    void markPublishedExceptionReleasesItsIdAndAllowsRetry() {
        Outbox outbox = outbox("inventory.initialize", "inventory.initialize");
        when(deliveryService.findPending()).thenReturn(List.of(outbox));
        doThrow(new DataAccessResourceFailureException("database unavailable"))
                .doNothing()
                .when(deliveryService).markPublished(outbox.getId());
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);
            correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        scheduler.deliverPendingMessages();
        scheduler.deliverPendingMessages();

        verify(rabbitTemplate, times(2)).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));
        verify(deliveryService, times(2)).markPublished(outbox.getId());
    }

    @Test
    void sendsDeadLetterEntriesThroughTheDedicatedExchange() {
        Outbox outbox = outbox("publication.dlq", "events.dlq");
        when(deliveryService.findPending()).thenReturn(List.of(outbox));
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);
            correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        scheduler.deliverPendingMessages();

        verify(rabbitTemplate).convertAndSend(
                eq("dlx.mvp.events"),
                eq("events.dlq"),
                eq(outbox.getMessagePayload()),
                any(MessagePostProcessor.class),
                any(CorrelationData.class));
    }

    @Test
    void doesNotRetryWhilePublisherConfirmationIsPending() {
        Outbox outbox = outbox("inventory.initialize", "inventory.initialize");
        when(deliveryService.findPending()).thenReturn(List.of(outbox));

        scheduler.deliverPendingMessages();
        scheduler.deliverPendingMessages();

        verify(rabbitTemplate, times(1)).convertAndSend(
                eq("ticketera.publication"),
                eq("inventory.initialize"),
                eq(outbox.getMessagePayload()),
                any(MessagePostProcessor.class),
                any(CorrelationData.class));
        verify(deliveryService, never()).markPublished(any());
    }

    private Outbox outbox(String messageType, String routingKey) {
        return new Outbox("evt-1", "pub-1", messageType, routingKey, "{\"eventId\":\"evt-1\"}");
    }
}
