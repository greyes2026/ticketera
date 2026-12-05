package com.ticketera.identidad.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionBlockedEvent;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionListener;
import org.springframework.amqp.rabbit.connection.ConnectionUnblockedEvent;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Sabe si la conexión que {@link RabbitTemplate} usa para publicar está bloqueada por el broker (B1, etapa 2a). Lo
 * usa {@link AuditRecorder} para omitir el respaldo directo cuando el bloqueo ya se conoce, en lugar de iniciar un
 * envío que quedaría esperando.
 *
 * <p>La conexión vigente se sigue con {@link ConnectionListener} y los avisos llegan como
 * {@link ConnectionBlockedEvent} y {@link ConnectionUnblockedEvent}, asociados por la conexión física de RabbitMQ
 * ({@code getDelegate()}). Solo se guarda la conexión vigente y si está bloqueada, bajo un mismo lock: un aviso de
 * otra conexión (por ejemplo, el aviso tardío de una conexión ya cerrada) se ignora, una conexión nueva empieza sin
 * bloqueo y, al cerrarse, la conexión deja de estar referenciada.
 *
 * <p>En las pruebas de integración, con la alarma de memoria de RabbitMQ, el aviso de bloqueo no llegó mientras la
 * conexión no publicaba y llegó después de un primer intento de publicación. Hasta recibir el aviso, el respaldo se
 * intenta como antes. No acota una escritura ya iniciada ni detecta un broker que no responde.
 */
@Component
public class AuditPublishConnectionState implements ConnectionListener {

    private static final Logger log = LoggerFactory.getLogger(AuditPublishConnectionState.class);

    private final Object lock = new Object();
    /** Conexión física de publicación vigente; {@code null} si no hay una abierta. */
    private com.rabbitmq.client.Connection current;
    /** Si el broker avisó que bloqueó la conexión vigente. */
    private boolean currentBlocked;

    public AuditPublishConnectionState(RabbitTemplate rabbitTemplate) {
        ConnectionFactory factory = rabbitTemplate.getConnectionFactory();
        if (rabbitTemplate.isUsePublisherConnection() && factory.getPublisherConnectionFactory() != null) {
            factory = factory.getPublisherConnectionFactory();
        }
        // Si la conexión ya existe, el registro invoca onCreate con ella.
        factory.addConnectionListener(this);
    }

    /** @return {@code true} si la conexión de publicación vigente está abierta y el broker avisó que la bloqueó. */
    public boolean isCurrentConnectionBlocked() {
        synchronized (lock) {
            return current != null && currentBlocked && current.isOpen();
        }
    }

    /** Conexión física de publicación vigente; {@code null} si no hay una abierta. Para las pruebas. */
    com.rabbitmq.client.Connection currentConnection() {
        synchronized (lock) {
            return current;
        }
    }

    @Override
    public void onCreate(Connection connection) {
        com.rabbitmq.client.Connection created = connection.getDelegate();
        synchronized (lock) {
            current = created;
            currentBlocked = false;
        }
    }

    @Override
    public void onClose(Connection connection) {
        com.rabbitmq.client.Connection closed = connection.getDelegate();
        synchronized (lock) {
            if (closed != null && closed == current) {
                current = null;
                currentBlocked = false;
            }
        }
    }

    @EventListener
    public void onBlocked(ConnectionBlockedEvent event) {
        com.rabbitmq.client.Connection connection = event.getConnection().getDelegate();
        synchronized (lock) {
            if (connection == null || connection != current) {
                return;
            }
            currentBlocked = true;
        }
        log.warn("Auditoría: RabbitMQ bloqueó la conexión de publicación (causa={}).", event.getReason());
    }

    @EventListener
    public void onUnblocked(ConnectionUnblockedEvent event) {
        com.rabbitmq.client.Connection connection = event.getConnection().getDelegate();
        synchronized (lock) {
            if (connection == null || connection != current || !currentBlocked) {
                return;
            }
            currentBlocked = false;
        }
        log.info("Auditoría: RabbitMQ desbloqueó la conexión de publicación.");
    }
}
