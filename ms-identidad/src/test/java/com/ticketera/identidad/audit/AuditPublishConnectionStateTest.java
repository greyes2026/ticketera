package com.ticketera.identidad.audit;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionBlockedEvent;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionUnblockedEvent;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B1, etapa 2a: estado de la conexión de publicación, sin broker. Reproduce de forma determinista el orden en que un
 * aviso de bloqueo de la conexión anterior se termina de procesar después de que esa conexión se cerró y se creó
 * otra: la conexión nueva no hereda el bloqueo y la anterior no queda referenciada.
 */
class AuditPublishConnectionStateTest {

    private final ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
    private final AuditPublishConnectionState state = newState();

    @Test
    void seRegistraComoListenerDeLaFabricaDelTemplate() {
        verify(connectionFactory).addConnectionListener(state);
    }

    @Test
    void elBloqueoYElDesbloqueoDeLaConexionVigenteSeReflejan() {
        com.rabbitmq.client.Connection first = physical(true);
        state.onCreate(wrapper(first));
        assertThat(state.isCurrentConnectionBlocked()).isFalse();

        state.onBlocked(new ConnectionBlockedEvent(wrapper(first), "low on memory"));
        assertThat(state.isCurrentConnectionBlocked()).isTrue();

        state.onUnblocked(new ConnectionUnblockedEvent(wrapper(first)));
        assertThat(state.isCurrentConnectionBlocked()).isFalse();
    }

    @Test
    void unAvisoDeOtraConexionSeIgnora() throws Exception {
        com.rabbitmq.client.Connection first = physical(true);
        com.rabbitmq.client.Connection other = physical(true);
        state.onCreate(wrapper(first));

        state.onBlocked(new ConnectionBlockedEvent(wrapper(other), "low on memory"));

        assertThat(state.isCurrentConnectionBlocked()).isFalse();
        assertThat(referencesOf(state, other)).isZero();
    }

    @Test
    void unaConexionVigenteYaCerradaNoCuentaComoBloqueada() {
        com.rabbitmq.client.Connection first = physical(true);
        state.onCreate(wrapper(first));
        state.onBlocked(new ConnectionBlockedEvent(wrapper(first), "low on memory"));

        when(first.isOpen()).thenReturn(false);

        assertThat(state.isCurrentConnectionBlocked()).isFalse();
    }

    @Test
    void bloqueadaYLuegoCerradaLaConexionNuevaEmpiezaSinBloqueoYLaAnteriorNoQuedaReferenciada() throws Exception {
        com.rabbitmq.client.Connection previous = physical(true);
        com.rabbitmq.client.Connection renewed = physical(true);
        state.onCreate(wrapper(previous));
        state.onBlocked(new ConnectionBlockedEvent(wrapper(previous), "low on memory"));

        state.onClose(wrapper(previous));
        state.onCreate(wrapper(renewed));

        assertThat(state.currentConnection()).isSameAs(renewed);
        assertThat(state.isCurrentConnectionBlocked()).isFalse();
        assertThat(referencesOf(state, previous)).isZero();
    }

    /**
     * Orden de la carrera: el aviso de la conexión anterior empieza a procesarse, la conexión se cierra (todavía
     * abierta a nivel de socket, como cuando la fábrica invoca onClose antes de cerrarla), se crea la nueva y recién
     * entonces el aviso termina. Los latches fijan ese orden.
     */
    @Test
    void unAvisoQueTerminaDespuesDelCierreYDeLaConexionNuevaNoSeHeredaNiRetieneLaAnterior() throws Exception {
        com.rabbitmq.client.Connection previous = physical(true);
        com.rabbitmq.client.Connection renewed = physical(true);
        state.onCreate(wrapper(previous));

        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        Connection lateWrapper = mock(Connection.class);
        when(lateWrapper.getDelegate()).thenAnswer(invocation -> {
            inside.countDown();
            assertThat(proceed.await(5, TimeUnit.SECONDS)).isTrue();
            return previous;
        });
        Thread notifier = new Thread(() -> state.onBlocked(new ConnectionBlockedEvent(lateWrapper, "low on memory")));
        notifier.start();
        assertThat(inside.await(5, TimeUnit.SECONDS)).as("el aviso empezó a procesarse").isTrue();

        state.onClose(wrapper(previous));
        state.onCreate(wrapper(renewed));
        proceed.countDown();
        notifier.join(5_000);

        assertThat(notifier.isAlive()).isFalse();
        assertThat(state.currentConnection()).isSameAs(renewed);
        assertThat(state.isCurrentConnectionBlocked()).as("la conexión nueva no hereda el bloqueo").isFalse();
        assertThat(referencesOf(state, previous)).as("la conexión anterior no queda referenciada").isZero();
    }

    private AuditPublishConnectionState newState() {
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        when(rabbitTemplate.getConnectionFactory()).thenReturn(connectionFactory);
        return new AuditPublishConnectionState(rabbitTemplate);
    }

    private static com.rabbitmq.client.Connection physical(boolean open) {
        com.rabbitmq.client.Connection connection = mock(com.rabbitmq.client.Connection.class);
        when(connection.isOpen()).thenReturn(open);
        return connection;
    }

    private static Connection wrapper(com.rabbitmq.client.Connection physical) {
        Connection connection = mock(Connection.class);
        when(connection.getDelegate()).thenReturn(physical);
        return connection;
    }

    /** Cuenta las referencias directas o en colecciones y mapas que el estado conserva hacia una conexión. */
    private static int referencesOf(Object owner, Object target) throws IllegalAccessException {
        int count = 0;
        for (Field field : owner.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object value = field.get(owner);
            if (value == target) {
                count++;
            } else if (value instanceof Collection<?> collection && collection.contains(target)) {
                count++;
            } else if (value instanceof Map<?, ?> map && (map.containsKey(target) || map.containsValue(target))) {
                count++;
            } else if (value instanceof java.util.concurrent.atomic.AtomicReference<?> reference
                    && reference.get() == target) {
                count++;
            }
        }
        return count;
    }
}
