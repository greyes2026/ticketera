package com.ticketera.identidad.support;

import com.ticketera.identidad.IdentidadApplication;
import org.flywaydb.core.Flyway;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Arranca Identidad de verdad (SpringApplication, no el contexto de prueba en caché) sobre una base de
 * datos nueva del contenedor PostgreSQL compartido, para probar el inicio y su rechazo.
 *
 * <p>La configuración general se pasa como argumentos de línea de comandos, la fuente de mayor
 * precedencia. Las variables {@code INITIAL_ADMIN_*}, que producción lee solo de la fuente de entorno,
 * se colocan en esa misma fuente (o, con {@link #startProcess}, como variables de entorno reales).
 */
public final class IdentidadLauncher {

    private IdentidadLauncher() {
    }

    /** Crea una base vacía en el contenedor y devuelve su nombre. */
    public static String createDatabase() {
        String name = "prov_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = DriverManager.getConnection(AbstractIntegrationTest.POSTGRES.getJdbcUrl(),
                AbstractIntegrationTest.POSTGRES.getUsername(), AbstractIntegrationTest.POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
        return name;
    }

    public static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + AbstractIntegrationTest.POSTGRES.getHost() + ":"
                + AbstractIntegrationTest.POSTGRES.getMappedPort(5432) + "/" + database;
    }

    public static JdbcTemplate jdbc(String database) {
        return new JdbcTemplate(new DriverManagerDataSource(jdbcUrl(database),
                AbstractIntegrationTest.POSTGRES.getUsername(), AbstractIntegrationTest.POSTGRES.getPassword()));
    }

    /** Aplica las migraciones sin arrancar Identidad, para preparar datos previos (por ejemplo, un CLIENTE). */
    public static void migrate(String database) {
        Flyway.configure()
                .dataSource(jdbcUrl(database), AbstractIntegrationTest.POSTGRES.getUsername(),
                        AbstractIntegrationTest.POSTGRES.getPassword())
                .load()
                .migrate();
    }

    /** Configuración válida por defecto: base indicada y par de claves de las pruebas. */
    public static Map<String, String> defaults(String database) {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("spring.datasource.url", jdbcUrl(database));
        properties.put("spring.datasource.username", AbstractIntegrationTest.POSTGRES.getUsername());
        properties.put("spring.datasource.password", AbstractIntegrationTest.POSTGRES.getPassword());
        properties.put("jwt.private-key", AbstractIntegrationTest.toPkcs8Pem(AbstractIntegrationTest.JWT_KEY_PAIR));
        properties.put("jwt.public-key", AbstractIntegrationTest.toX509Pem(AbstractIntegrationTest.JWT_KEY_PAIR));
        properties.put("spring.main.banner-mode", "off");
        properties.put("server.port", "0");
        // Estas pruebas no usan RabbitMQ: sin retransmisor ni listener de ACK (4.2) en segundo plano.
        properties.put("audit.relay.enabled", "false");
        properties.put("audit.ack.listener.enabled", "false");
        return properties;
    }

    public static String postgresUser() {
        return AbstractIntegrationTest.POSTGRES.getUsername();
    }

    public static String postgresPassword() {
        return AbstractIntegrationTest.POSTGRES.getPassword();
    }

    /**
     * Arranca en esta JVM. {@code environmentVariables} se colocan en la fuente {@code systemEnvironment}
     * (la que lee producción); un valor {@code null} deja la variable ausente.
     */
    public static ConfigurableApplicationContext start(Map<String, String> properties,
                                                       Map<String, String> environmentVariables,
                                                       WebApplicationType web,
                                                       ApplicationListener<?>... listeners) {
        String[] args = properties.entrySet().stream()
                .map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);
        return new SpringApplicationBuilder(IdentidadApplication.class)
                .web(web)
                .initializers(context -> TestEnvironmentVariables.apply(context.getEnvironment(), environmentVariables))
                .listeners(listeners)
                .run(args);
    }

    /**
     * Arranca Identidad como proceso aparte, con servidor web y configurada solo con variables de entorno
     * reales del sistema operativo, igual que en producción. Espera a que Tomcat escuche y devuelve el
     * proceso con su puerto y su salida (stdout y stderr). Un valor {@code null} deja la variable ausente.
     */
    public static IdentidadProcess startProcess(String database, Map<String, String> environmentVariables) {
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                IdentidadApplication.class.getName());
        Map<String, String> environment = builder.environment();
        environment.keySet().removeIf(name -> name.startsWith("INITIAL_ADMIN_") || name.startsWith("JWT_")
                || name.startsWith("SPRING_") || name.startsWith("SERVER_"));
        environment.put("CLASSPATH", System.getProperty("java.class.path"));
        environment.put("SPRING_DATASOURCE_URL", jdbcUrl(database));
        environment.put("SPRING_DATASOURCE_USERNAME", postgresUser());
        environment.put("SPRING_DATASOURCE_PASSWORD", postgresPassword());
        environment.put("JWT_PRIVATE_KEY", AbstractIntegrationTest.toPkcs8Pem(AbstractIntegrationTest.JWT_KEY_PAIR));
        environment.put("JWT_PUBLIC_KEY", AbstractIntegrationTest.toX509Pem(AbstractIntegrationTest.JWT_KEY_PAIR));
        environment.put("SERVER_PORT", "0");
        environment.put("SPRING_MAIN_BANNER_MODE", "off");
        // Estas pruebas no usan RabbitMQ: sin retransmisor ni listener de ACK (4.2) en segundo plano.
        environment.put("AUDIT_RELAY_ENABLED", "false");
        environment.put("AUDIT_ACK_LISTENER_ENABLED", "false");
        environmentVariables.forEach((name, value) -> {
            if (value == null) {
                environment.remove(name);
            } else {
                environment.put(name, value);
            }
        });
        builder.redirectErrorStream(true);
        try {
            return new IdentidadProcess(builder.start());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** Identidad en un proceso aparte; {@link #close()} lo detiene y conserva su salida completa. */
    public static final class IdentidadProcess implements AutoCloseable {

        private static final Pattern TOMCAT_PORT = Pattern.compile("Tomcat started on port (\\d+)");
        private static final long START_TIMEOUT_SECONDS = 120;

        private final Process process;
        private final StringBuffer output = new StringBuffer();
        private final CompletableFuture<Integer> port = new CompletableFuture<>();
        private final Thread reader;

        private IdentidadProcess(Process process) {
            this.process = process;
            this.reader = new Thread(this::readOutput, "salida-identidad");
            this.reader.setDaemon(true);
            this.reader.start();
        }

        private void readOutput() {
            try (BufferedReader lines = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    output.append(line).append('\n');
                    Matcher matcher = TOMCAT_PORT.matcher(line);
                    if (matcher.find()) {
                        port.complete(Integer.parseInt(matcher.group(1)));
                    }
                }
            } catch (IOException exception) {
                port.completeExceptionally(exception);
            }
            port.completeExceptionally(new IllegalStateException("Identidad terminó sin abrir el puerto."));
        }

        /** Puerto HTTP, una vez que Tomcat escucha. Falla si el proceso termina antes o vence el plazo. */
        public int port() throws Exception {
            return port.get(START_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        public String output() {
            return output.toString();
        }

        @Override
        public void close() throws Exception {
            process.destroy();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor(30, TimeUnit.SECONDS);
            }
            reader.join(TimeUnit.SECONDS.toMillis(30));
        }
    }
}
