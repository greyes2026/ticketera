package com.ticketera.eventos.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicationAmqpConfigurationTest {

    @Test
    void initializationResultQueueUsesTheConfiguredDeadLetterRoute() {
        Queue queue = new PublicationAmqpConfiguration().initializationResultQueue(
                "events.inventory.initialization.result",
                "dlx.mvp.events",
                "events.dlq");

        assertEquals("events.inventory.initialization.result", queue.getName());
        assertTrue(queue.isDurable());
        assertFalse(queue.isAutoDelete());
        assertEquals(Map.of(
                "x-dead-letter-exchange", "dlx.mvp.events",
                "x-dead-letter-routing-key", "events.dlq"), queue.getArguments());
    }
}
