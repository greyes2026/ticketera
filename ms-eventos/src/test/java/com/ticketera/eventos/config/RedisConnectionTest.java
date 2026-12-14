package com.ticketera.eventos.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba optativa contra un Redis 7 descartable en 127.0.0.1:6380, que debe estar iniciado.
 * Se activa con EVENTOS_REDIS_IT_ENABLED=true; la variable no permite elegir otro servidor. No escribe claves.
 */
@EnabledIfEnvironmentVariable(named = "EVENTOS_REDIS_IT_ENABLED", matches = "true")
class RedisConnectionTest {

    @Test
    void respondsToPing() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(RedisAutoConfiguration.class))
                .withPropertyValues("spring.data.redis.host=127.0.0.1", "spring.data.redis.port=6380")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    try (RedisConnection connection = context.getBean(RedisConnectionFactory.class).getConnection()) {
                        assertThat(connection.ping()).isEqualTo("PONG");
                        assertThat(connection.serverCommands().info("server").getProperty("redis_version"))
                                .startsWith("7.");
                    }
                });
    }
}
