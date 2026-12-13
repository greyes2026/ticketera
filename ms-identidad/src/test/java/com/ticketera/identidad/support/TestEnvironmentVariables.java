package com.ticketera.identidad.support;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.HashMap;
import java.util.Map;

/**
 * Coloca variables de entorno de prueba en la fuente {@code systemEnvironment}, la misma que lee
 * producción, para arranques dentro de la JVM de pruebas. Un valor {@code null} elimina la variable
 * (ausente), aunque esté definida en la máquina.
 */
public class TestEnvironmentVariables implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    /** Usado por el contexto compartido de {@link AbstractIntegrationTest}. */
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        Map<String, String> variables = new HashMap<>();
        variables.put("INITIAL_ADMIN_EMAIL", AbstractIntegrationTest.TEST_ADMIN_EMAIL);
        variables.put("INITIAL_ADMIN_PASSWORD", AbstractIntegrationTest.TEST_ADMIN_PASSWORD);
        apply(context.getEnvironment(), variables);
    }

    public static void apply(ConfigurableEnvironment environment, Map<String, String> variables) {
        Map<String, Object> merged = new HashMap<>(System.getenv());
        variables.forEach((name, value) -> {
            if (value == null) {
                merged.remove(name);
            } else {
                merged.put(name, value);
            }
        });
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        merged));
    }
}
