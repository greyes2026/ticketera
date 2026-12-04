package com.ticketera.identidad.audit;

import com.ticketera.identidad.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1, etapa 2c.3, puntos 1 y 2, con la configuración vigente. Punto 1: valores efectivos de la
 * {@code ConnectionFactory} de RabbitMQ que arma Spring Boot ({@code channelRpcTimeout}, {@code handshakeTimeout},
 * {@code connectionTimeout}). Punto 2: con {@code spring.rabbitmq.host/port} apuntando a un par TCP silencioso, la
 * conexión TCP se establece y el handshake AMQP no recibe respuesta; se mide con reloj monotónico cuándo falla
 * {@code createConnection()} y se verifica que no se adquirió ninguna conexión del pool de PostgreSQL. amqp-client
 * 5.25.0 espera {@code connection.start} durante {@code handshakeTimeout / 2} ({@code AMQConnection.start}).
 * {@link RabbitConnectionTimeoutsLimitedTest} repite los mismos casos con límites activados solo en la prueba.
 */
@DirtiesContext
@Import(RequestBudgetSupport.Recording.class)
class RabbitConnectionTimeoutsCurrentConfigTest extends AbstractIntegrationTest {

    /** Lo comparte la subclase con límites; se cierra al terminar la JVM de pruebas (hilo daemon). */
    static final SilentAmqpPeer PEER = startPeer();
    private static final long SLACK_MILLIS = 2_000;

    @Autowired
    CachingConnectionFactory connectionFactory;

    @DynamicPropertySource
    static void silentPeer(DynamicPropertyRegistry registry) {
        registry.add("spring.rabbitmq.host", PEER::host);
        registry.add("spring.rabbitmq.port", PEER::port);
    }

    /** Valores esperados: los vigentes (amqp-client y {@code application.yml}). */
    int expectedChannelRpcTimeoutMillis() {
        return 600_000;
    }

    int expectedHandshakeTimeoutMillis() {
        return 10_000;
    }

    String scenario() {
        return "configuración vigente";
    }

    String effectiveValues() {
        return "channelRpcTimeout 10 min y handshakeTimeout 10 s (por defecto, no configurados); "
                + "connectionTimeout 2 s (application.yml)";
    }

    String classification() {
        return "límite por defecto verificado (no configurado)";
    }

    @Test
    void puntoUnoValoresEfectivosDeLaConnectionFactory() {
        com.rabbitmq.client.ConnectionFactory rabbit = connectionFactory.getRabbitConnectionFactory();

        assertThat(rabbit.getChannelRpcTimeout()).isEqualTo(expectedChannelRpcTimeoutMillis());
        assertThat(rabbit.getHandshakeTimeout()).isEqualTo(expectedHandshakeTimeoutMillis());
        assertThat(rabbit.getConnectionTimeout()).as("spring.rabbitmq.connection-timeout").isEqualTo(2_000);
        RequestBudgetSupport.report("valores efectivos de RabbitMQ, " + scenario(), effectiveValues(),
                "channelRpcTimeout " + rabbit.getChannelRpcTimeout() + " ms, handshakeTimeout "
                        + rabbit.getHandshakeTimeout() + " ms, connectionTimeout " + rabbit.getConnectionTimeout()
                        + " ms", "valor efectivo verificado");
    }

    @Test
    @Timeout(60)
    void puntoDosElHandshakeConUnParSilenciosoFallaPorElLimiteDeHandshake() {
        int handshake = connectionFactory.getRabbitConnectionFactory().getHandshakeTimeout();
        long expected = handshake / 2;
        int acceptedBefore = PEER.acceptedCount();
        RequestBudgetSupport.reset();
        RequestBudgetSupport.trackCurrentThread();

        long start = System.nanoTime();
        RuntimeException failure = null;
        try (Connection ignored = connectionFactory.createConnection()) {
            // No debería llegar: el par nunca envía connection.start.
        } catch (RuntimeException exception) {
            failure = exception;
        }
        long elapsed = RequestBudgetSupport.elapsedMillis(start);

        assertThat(failure).as("la conexión AMQP falló").isNotNull();
        assertThat(PEER.acceptedCount() - acceptedBefore).as("la conexión TCP se estableció (un intento)")
                .isEqualTo(1);
        assertThat(hasCause(failure, TimeoutException.class)).as("venció la espera del handshake").isTrue();
        assertThat(elapsed).isBetween(expected, expected + SLACK_MILLIS);
        assertThat(RequestBudgetSupport.acquisitions()).as("no se adquirió ninguna conexión del pool de PostgreSQL")
                .isEmpty();
        RequestBudgetSupport.report("handshake AMQP con par TCP silencioso, " + scenario(), effectiveValues(),
                elapsed + " ms, " + failure.getClass().getSimpleName() + " (causa "
                        + TimeoutException.class.getSimpleName() + "); TCP aceptada; 0 conexiones del pool",
                classification() + "; corta a handshakeTimeout / 2 = " + expected + " ms");
    }

    private static SilentAmqpPeer startPeer() {
        try {
            return new SilentAmqpPeer();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
        for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }
}
