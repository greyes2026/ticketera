package com.ticketera.identidad.audit;

import org.springframework.amqp.core.Binding;

/**
 * Nombres de la topología de auditoría para las pruebas. La topología la declara el propio servicio
 * ({@link AuditTopologyConfig}); las pruebas no la predeclaran.
 */
final class AuditTestTopology {

    static final String EVENTS_EXCHANGE = AuditTopologyConfig.EVENTS_EXCHANGE;
    static final String EVENTS_QUEUE = AuditTopologyConfig.EVENTS_QUEUE;
    static final String EVENTS_ROUTING_KEY = AuditTopologyConfig.EVENTS_ROUTING_KEY;
    static final String ACK_EXCHANGE = AuditTopologyConfig.ACK_EXCHANGE;
    static final String ACK_QUEUE = "identity.audit.ack";
    static final String ACK_ROUTING_KEY = "identity";

    private AuditTestTopology() {
    }

    /** Binding de {@code audit.events}, para las pruebas que quitan y restauran la ruta. */
    static Binding eventsBinding() {
        return new Binding(EVENTS_QUEUE, Binding.DestinationType.QUEUE, EVENTS_EXCHANGE, EVENTS_ROUTING_KEY, null);
    }
}
