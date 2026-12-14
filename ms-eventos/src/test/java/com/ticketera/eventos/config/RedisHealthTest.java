package com.ticketera.eventos.config;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contexto web mínimo, sin PostgreSQL ni RabbitMQ, con Redis apuntando a un puerto cerrado. */
class RedisHealthTest {

    @Nested
    @SpringBootTest(classes = MinimalApplication.class)
    @AutoConfigureMockMvc
    class WithProjectConfiguration {

        @Autowired
        private MockMvc mockMvc;
        @Autowired
        private RedisConnectionFactory connectionFactory;

        @DynamicPropertySource
        static void unavailableRedis(DynamicPropertyRegistry registry) {
            pointToClosedPort(registry);
        }

        @Test
        void healthStaysUpWhenRedisIsUnavailable() throws Exception {
            assertThrows(RedisConnectionFailureException.class, () -> connectionFactory.getConnection().ping());

            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));
        }
    }

    /** Control: demuestra que la propiedad del proyecto es la que evita el 503. */
    @Nested
    @SpringBootTest(classes = MinimalApplication.class, properties = "management.health.redis.enabled=true")
    @AutoConfigureMockMvc
    class WithRedisIndicatorEnabled {

        @Autowired
        private MockMvc mockMvc;

        @DynamicPropertySource
        static void unavailableRedis(DynamicPropertyRegistry registry) {
            pointToClosedPort(registry);
        }

        @Test
        void healthWouldBeDown() throws Exception {
            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.status").value("DOWN"));
        }
    }

    private static void pointToClosedPort(DynamicPropertyRegistry registry) {
        int port = closedPort();
        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> port);
    }

    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, RabbitAutoConfiguration.class})
    @Import(EventApiSecurityConfiguration.class)
    static class MinimalApplication {
    }
}
