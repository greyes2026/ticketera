package com.ticketera.identidad.audit;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Contenedor propio para el listener de ACK de Bitácora, independiente de la configuración global de listeners:
 * <ul>
 *   <li>confirma cada mensaje al terminar el método y nunca lo reencola, para evitar bucles si la base falla
 *       (el evento queda pendiente y el próximo reenvío genera otro ACK);</li>
 *   <li>tolera que la cola todavía no exista (por ejemplo, si el broker no estaba disponible al arrancar) y
 *       reintenta; la cola la declara {@link AuditTopologyConfig}.</li>
 * </ul>
 */
@Configuration
public class AuditAckListenerConfig {

    public static final String CONTAINER_FACTORY = "auditAckContainerFactory";

    @Bean(CONTAINER_FACTORY)
    public SimpleRabbitListenerContainerFactory auditAckContainerFactory(ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setAcknowledgeMode(AcknowledgeMode.AUTO);
        factory.setDefaultRequeueRejected(false);
        factory.setMissingQueuesFatal(false);
        return factory;
    }
}
