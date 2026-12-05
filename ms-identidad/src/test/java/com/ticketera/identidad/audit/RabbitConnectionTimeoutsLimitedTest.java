package com.ticketera.identidad.audit;

import org.springframework.boot.autoconfigure.amqp.ConnectionFactoryCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * B1, etapa 2c.3, puntos 1 y 2, con límites activados solo en esta prueba:
 * {@code spring.rabbitmq.channel-rpc-timeout=2s} y {@code handshakeTimeout} de 1 s mediante un
 * {@link ConnectionFactoryCustomizer} de prueba. Repite los casos de
 * {@link RabbitConnectionTimeoutsCurrentConfigTest} con esos valores esperados.
 */
@TestPropertySource(properties = "spring.rabbitmq.channel-rpc-timeout=2s")
@Import(RabbitConnectionTimeoutsLimitedTest.HandshakeLimit.class)
class RabbitConnectionTimeoutsLimitedTest extends RabbitConnectionTimeoutsCurrentConfigTest {

    @TestConfiguration
    static class HandshakeLimit {
        @Bean
        ConnectionFactoryCustomizer handshakeTimeoutForTest() {
            return factory -> factory.setHandshakeTimeout(1_000);
        }
    }

    @Override
    int expectedChannelRpcTimeoutMillis() {
        return 2_000;
    }

    @Override
    int expectedHandshakeTimeoutMillis() {
        return 1_000;
    }

    @Override
    String scenario() {
        return "límite de prueba";
    }

    @Override
    String effectiveValues() {
        return "channelRpcTimeout 2 s y handshakeTimeout 1 s (solo en la prueba); connectionTimeout 2 s "
                + "(application.yml)";
    }

    @Override
    String classification() {
        return "límite configurado solo en prueba y verificado";
    }
}
