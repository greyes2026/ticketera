package com.ticketera.bitacora.audit;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Contenedor propio para el consumidor central de {@code audit.events}, independiente de la configuración global
 * de listeners (y de su reintento):
 * <ul>
 *   <li>confirmación manual: el consumidor confirma el mensaje después de persistirlo, lo rechaza sin reencolar
 *       si está mal formado y lo devuelve a la cola, tras una espera, si falla la persistencia;</li>
 *   <li>un único consumidor;</li>
 *   <li>tolera que la cola todavía no exista y reintenta; la cola la declara {@link AuditTopologyConfig}.</li>
 * </ul>
 */
@Configuration
public class AuditEventConsumerConfig {

    public static final String CONTAINER_FACTORY = "auditEventContainerFactory";

    @Bean(CONTAINER_FACTORY)
    public SimpleRabbitListenerContainerFactory auditEventContainerFactory(ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setConcurrentConsumers(1);
        factory.setMaxConcurrentConsumers(1);
        factory.setDefaultRequeueRejected(false);
        factory.setMissingQueuesFatal(false);
        return factory;
    }
}
