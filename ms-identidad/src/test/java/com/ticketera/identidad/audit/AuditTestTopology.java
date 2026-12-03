package com.ticketera.identidad.audit;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.testcontainers.containers.RabbitMQContainer;

/**
 * Topología de auditoría de contratos-v2.md (sección 3), declarada solo por las pruebas: quién la aprovisiona
 * fuera de ellas sigue sin decidirse. Se declara antes de arrancar el contexto, para que el listener de ACK
 * encuentre su cola desde el inicio.
 */
final class AuditTestTopology {

    static final String EVENTS_EXCHANGE = "ticketera.audit";
    static final String EVENTS_QUEUE = "audit.events";
    static final String EVENTS_ROUTING_KEY = "audit.event";
    static final String ACK_EXCHANGE = "ticketera.audit.ack";
    static final String ACK_QUEUE = "identity.audit.ack";
    static final String ACK_ROUTING_KEY = "identity";

    private AuditTestTopology() {
    }

    static void declare(RabbitMQContainer rabbit) {
        CachingConnectionFactory connectionFactory = new CachingConnectionFactory(rabbit.getHost(), rabbit.getAmqpPort());
        connectionFactory.setUsername(rabbit.getAdminUsername());
        connectionFactory.setPassword(rabbit.getAdminPassword());
        try {
            RabbitAdmin admin = new RabbitAdmin(connectionFactory);
            admin.declareExchange(new DirectExchange(EVENTS_EXCHANGE, true, false));
            admin.declareQueue(new Queue(EVENTS_QUEUE, true));
            admin.declareBinding(eventsBinding());
            admin.declareExchange(new DirectExchange(ACK_EXCHANGE, true, false));
            admin.declareQueue(new Queue(ACK_QUEUE, true));
            admin.declareBinding(new Binding(ACK_QUEUE, Binding.DestinationType.QUEUE, ACK_EXCHANGE, ACK_ROUTING_KEY, null));
        } finally {
            connectionFactory.destroy();
        }
    }

    static Binding eventsBinding() {
        return new Binding(EVENTS_QUEUE, Binding.DestinationType.QUEUE, EVENTS_EXCHANGE, EVENTS_ROUTING_KEY, null);
    }
}
