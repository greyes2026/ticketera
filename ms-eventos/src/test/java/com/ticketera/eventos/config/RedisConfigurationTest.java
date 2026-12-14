package com.ticketera.eventos.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Comprueba la conexión resultante de application.yml sin abrirla: no requiere un servidor Redis. */
class RedisConfigurationTest {

    @Test
    void usesInitialValuesWhenNoVariableIsDefined() {
        assertConnection(Map.of(), "127.0.0.1", 6379, Duration.ofSeconds(1), Duration.ofSeconds(1));
    }

    @Test
    void hostCanBeOverridden() {
        assertConnection(Map.of("SPRING_DATA_REDIS_HOST", "redis.example.test"),
                "redis.example.test", 6379, Duration.ofSeconds(1), Duration.ofSeconds(1));
    }

    @Test
    void portCanBeOverridden() {
        assertConnection(Map.of("SPRING_DATA_REDIS_PORT", "6390"),
                "127.0.0.1", 6390, Duration.ofSeconds(1), Duration.ofSeconds(1));
    }

    @Test
    void connectTimeoutCanBeOverriddenIndependently() {
        assertConnection(Map.of("SPRING_DATA_REDIS_CONNECT_TIMEOUT", "250ms"),
                "127.0.0.1", 6379, Duration.ofMillis(250), Duration.ofSeconds(1));
    }

    @Test
    void responseTimeoutCanBeOverriddenIndependently() {
        assertConnection(Map.of("SPRING_DATA_REDIS_TIMEOUT", "3s"),
                "127.0.0.1", 6379, Duration.ofSeconds(1), Duration.ofSeconds(3));
    }

    @Test
    void redisRepositoriesAreDisabled() {
        runner(Map.of()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(RedisRepositoriesAutoConfiguration.class);
        });
    }

    private static void assertConnection(Map<String, Object> variables, String host, int port,
                                         Duration connectTimeout, Duration timeout) {
        runner(variables).run(context -> {
            assertThat(context).hasNotFailed();
            LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
            assertThat(factory.getHostName()).isEqualTo(host);
            assertThat(factory.getPort()).isEqualTo(port);
            assertThat(factory.getClientConfiguration().getCommandTimeout()).isEqualTo(timeout);
            assertThat(factory.getClientConfiguration().getClientOptions().orElseThrow()
                    .getSocketOptions().getConnectTimeout()).isEqualTo(connectTimeout);
        });
    }

    private static ApplicationContextRunner runner(Map<String, Object> variables) {
        return new ApplicationContextRunner()
                // Reemplaza las variables reales para que el resultado no dependa de la máquina.
                .withInitializer(context -> context.getEnvironment().getPropertySources().replace(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new SystemEnvironmentPropertySource(
                                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables)))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(
                        RedisAutoConfiguration.class, RedisRepositoriesAutoConfiguration.class));
    }
}
