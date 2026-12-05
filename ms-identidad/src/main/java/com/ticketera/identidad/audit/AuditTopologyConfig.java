package com.ticketera.identidad.audit;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Topología de auditoría de contratos-v2.md (sección 3, "Topología RabbitMQ"), declarada por el propio servicio.
 * <ul>
 *   <li>Recursos compartidos, con los mismos argumentos en todos los servicios: el exchange directo y durable
 *       {@code ticketera.audit}, la cola durable {@code audit.events} con su binding {@code audit.event} y el
 *       exchange directo y durable {@code ticketera.audit.ack}. Así cada servicio puede publicar sin depender del orden de arranque
 *       de los demás.</li>
 *   <li>Solo la cola durable de ACK de este servicio, con el binding cuya routing key es su {@code service}.</li>
 * </ul>
 * Sin argumentos adicionales ni DLQ, que el contrato no define. Spring AMQP declara al abrir cada conexión con el
 * broker; volver a declarar un recurso existente con los mismos argumentos no tiene efecto.
 */
@Configuration
public class AuditTopologyConfig {

    public static final String EVENTS_EXCHANGE = AuditDirectPublisher.EXCHANGE;
    public static final String EVENTS_QUEUE = "audit.events";
    public static final String EVENTS_ROUTING_KEY = AuditDirectPublisher.ROUTING_KEY;
    public static final String ACK_EXCHANGE = "ticketera.audit.ack";

    @Bean
    public Declarables auditTopology(@Value("${audit.ack.queue:identity.audit.ack}") String ackQueueName) {
        DirectExchange eventsExchange = new DirectExchange(EVENTS_EXCHANGE, true, false);
        Queue eventsQueue = new Queue(EVENTS_QUEUE, true, false, false);
        DirectExchange ackExchange = new DirectExchange(ACK_EXCHANGE, true, false);
        Queue ackQueue = new Queue(ackQueueName, true, false, false);
        return new Declarables(
                eventsExchange, eventsQueue, BindingBuilder.bind(eventsQueue).to(eventsExchange).with(EVENTS_ROUTING_KEY),
                ackExchange, ackQueue, BindingBuilder.bind(ackQueue).to(ackExchange).with(AuditEvents.SERVICE));
    }
}
