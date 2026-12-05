package com.ticketera.identidad.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.support.IdentidadLauncher;
import com.ticketera.identidad.support.IdentidadLauncher.IdentidadProcess;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tarea 1.4: aprovisionamiento del Administrador inicial y rechazo de configuración incompleta.
 * Cada prueba arranca Identidad de verdad sobre una base nueva, sin el contexto de prueba compartido.
 */
@ExtendWith(OutputCaptureExtension.class)
class InitialAdminProvisioningTest {

    private static final String ADMIN_EMAIL_INPUT = "  Admin.Inicial@Example.TEST ";
    private static final String ADMIN_EMAIL = "admin.inicial@example.test";
    private static final String ADMIN_PASSWORD = "Secreto-Inicial-9x7Q";
    private static final long TIMEOUT_SECONDS = 120;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();

    // ---------------------------------------------------------------- creación

    @Test
    void creaElAdministradorConIdGeneradoHashYSoloRolAdministrador(CapturedOutput output) {
        String database = IdentidadLauncher.createDatabase();

        startAndClose(database, ADMIN_EMAIL_INPUT, ADMIN_PASSWORD);

        JdbcTemplate jdbc = IdentidadLauncher.jdbc(database);
        List<Map<String, Object>> users = jdbc.queryForList("SELECT id, email, password_hash FROM users");
        assertThat(users).hasSize(1);
        Map<String, Object> admin = users.get(0);
        assertThat(admin.get("id")).isInstanceOf(UUID.class);
        assertThat(admin.get("email")).isEqualTo(ADMIN_EMAIL);
        String hash = (String) admin.get("password_hash");
        assertThat(hash).isNotEqualTo(ADMIN_PASSWORD).startsWith("$2");
        assertThat(bcrypt.matches(ADMIN_PASSWORD, hash)).isTrue();
        assertThat(roles(jdbc, (UUID) admin.get("id"))).containsExactly("ADMINISTRADOR");
        assertNoSecretsLogged(output);
    }

    // ---------------------------------------------------------------- reinicios

    @Test
    void reiniciosConLaMismaOtraOSinConfiguracionNoModificanNada(CapturedOutput output) {
        String database = IdentidadLauncher.createDatabase();
        startAndClose(database, ADMIN_EMAIL_INPUT, ADMIN_PASSWORD);
        JdbcTemplate jdbc = IdentidadLauncher.jdbc(database);
        List<Map<String, Object>> before = snapshot(jdbc);

        startAndClose(database, ADMIN_EMAIL_INPUT, ADMIN_PASSWORD);
        assertThat(snapshot(jdbc)).isEqualTo(before);

        startAndClose(database, "otro.admin@example.test", "Otra-Clave-Distinta-1");
        assertThat(snapshot(jdbc)).isEqualTo(before);

        // Con un Administrador existente las variables no se validan: ausentes, el inicio sigue.
        startAndClose(database, null, null);
        assertThat(snapshot(jdbc)).isEqualTo(before);

        assertThat(before).hasSize(1);
        assertThat(output).contains("Aprovisionamiento del Administrador inicial omitido");
        assertNoSecretsLogged(output);
    }

    // ---------------------------------------------------------------- conflicto con un CLIENTE

    @Test
    void correoDeUnClienteImpideElInicioSinModificarLaCuenta(CapturedOutput output) {
        String database = IdentidadLauncher.createDatabase();
        IdentidadLauncher.migrate(database);
        JdbcTemplate jdbc = IdentidadLauncher.jdbc(database);
        UUID clientId = UUID.randomUUID();
        String clientHash = bcrypt.encode("clave-del-cliente");
        jdbc.update("INSERT INTO users (id, email, password_hash) VALUES (?, ?, ?)", clientId, ADMIN_EMAIL, clientHash);
        jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'CLIENTE')", clientId);
        List<Map<String, Object>> before = snapshot(jdbc);

        // Mismo correo con mayúsculas y espacios: choca tras normalizar.
        assertStartupRejected(database, ADMIN_EMAIL_INPUT, ADMIN_PASSWORD,
                "INITIAL_ADMIN_EMAIL corresponde a una cuenta existente sin rol ADMINISTRADOR");

        assertThat(snapshot(jdbc)).isEqualTo(before);
        assertThat(roles(jdbc, clientId)).containsExactly("CLIENTE");
        assertThat(adminCount(jdbc)).isZero();
        assertNoSecretsLogged(output);
    }

    // ---------------------------------------------------------------- configuración ausente o inválida

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidAdminConfigurations")
    void configuracionAusenteOInvalidaImpideElInicio(String caso, String email, String password,
                                                     String expectedMessage, CapturedOutput output) {
        String database = IdentidadLauncher.createDatabase();

        assertStartupRejected(database, email, password, expectedMessage);

        assertThat(IdentidadLauncher.jdbc(database).queryForObject("SELECT COUNT(*) FROM users", Integer.class))
                .isZero();
        assertNoSecretsLogged(output);
        // Además, los valores inválidos propios de cada caso.
        if (password != null && !password.isEmpty()) {
            assertThat(output.getAll()).doesNotContain(password);
        }
        if (email != null && !email.isBlank()) {
            assertThat(output.getAll()).doesNotContainIgnoringCase(email.strip());
        }
    }

    static Stream<Arguments> invalidAdminConfigurations() {
        // null = variable de entorno no definida.
        return Stream.of(
                Arguments.of("falta el correo", null, ADMIN_PASSWORD, "falta INITIAL_ADMIN_EMAIL"),
                Arguments.of("correo vacío", "", ADMIN_PASSWORD, "falta INITIAL_ADMIN_EMAIL"),
                Arguments.of("correo en blanco", "   ", ADMIN_PASSWORD, "falta INITIAL_ADMIN_EMAIL"),
                Arguments.of("falta la contraseña", ADMIN_EMAIL_INPUT, null, "falta INITIAL_ADMIN_PASSWORD"),
                Arguments.of("contraseña vacía", ADMIN_EMAIL_INPUT, "", "falta INITIAL_ADMIN_PASSWORD"),
                Arguments.of("faltan ambas", null, null, "faltan INITIAL_ADMIN_EMAIL e INITIAL_ADMIN_PASSWORD"),
                Arguments.of("correo inválido", "no-es-un-correo", ADMIN_PASSWORD,
                        "INITIAL_ADMIN_EMAIL no es un correo válido"),
                Arguments.of("contraseña de 7 caracteres", ADMIN_EMAIL_INPUT, "Corta-7",
                        "INITIAL_ADMIN_PASSWORD no cumple las reglas"),
                Arguments.of("contraseña de 73 bytes", ADMIN_EMAIL_INPUT, "x".repeat(73),
                        "INITIAL_ADMIN_PASSWORD no cumple las reglas"));
    }

    /** Arranque web real con una clave ausente o malformada: Identidad no inicia ni abre el puerto. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidKeyConfigurations")
    void clavesJwtAusentesOMalformadasImpidenElInicio(String caso, String property, String value,
                                                     String expectedMessage, CapturedOutput output) {
        String database = IdentidadLauncher.createDatabase();
        Map<String, String> properties = IdentidadLauncher.defaults(database);
        properties.put(property, value);
        AtomicReference<Boolean> serverStarted = new AtomicReference<>(false);
        ApplicationListener<ApplicationEvent> listener = event -> {
            if (event instanceof WebServerInitializedEvent) {
                serverStarted.set(true);
            }
        };

        assertThatThrownBy(() -> IdentidadLauncher.start(properties, adminVariables(ADMIN_EMAIL_INPUT, ADMIN_PASSWORD),
                WebApplicationType.SERVLET, listener).close())
                .extracting(InitialAdminProvisioningTest::mostSpecificCause, InstanceOfAssertFactories.THROWABLE)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(expectedMessage);

        assertThat(serverStarted.get()).as("el servidor web llegó a iniciarse").isFalse();
        // Las claves se validan antes del aprovisionamiento: no se crea ninguna cuenta.
        assertThat(userCountIfMigrated(database)).isZero();
        assertNoSecretsLogged(output);
    }

    static Stream<Arguments> invalidKeyConfigurations() {
        return Stream.of(
                Arguments.of("falta JWT_PUBLIC_KEY", "jwt.public-key", "", "JWT_PUBLIC_KEY no está configurada"),
                Arguments.of("falta JWT_PRIVATE_KEY", "jwt.private-key", "", "JWT_PRIVATE_KEY no está configurada"),
                Arguments.of("JWT_PUBLIC_KEY malformada", "jwt.public-key", "no-es-una-clave",
                        "JWT_PUBLIC_KEY no es una clave pública RSA válida"),
                Arguments.of("JWT_PRIVATE_KEY malformada", "jwt.private-key", "no-es-una-clave",
                        "JWT_PRIVATE_KEY no es una clave privada RSA válida"));
    }

    // ---------------------------------------------------------------- arranques concurrentes

    /**
     * Dos instancias en curso al mismo tiempo sobre una base vacía. La prueba retiene el bloqueo consultivo
     * del aprovisionamiento y observa en PostgreSQL que ambas quedan esperándolo a la vez, es decir, que
     * las dos están dentro de la sección crítica; al liberarlo, se serializan: ambas inician y hay un solo
     * Administrador.
     *
     * <p>La segunda se lanza cuando la primera ya está bloqueada en el aprovisionamiento: dos
     * SpringApplication que inicializan el logging a la vez en la misma JVM compiten por Logback (algo que
     * no ocurre entre procesos reales) y una moriría antes de llegar a la sección crítica.
     */
    @Test
    void dosArranquesConcurrentesSeSerializanYCreanUnSoloAdministrador(CapturedOutput output) throws Exception {
        String database = IdentidadLauncher.createDatabase();
        IdentidadLauncher.migrate(database);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection holder = DriverManager.getConnection(IdentidadLauncher.jdbcUrl(database),
                postgresUser(), postgresPassword());
             Statement statement = holder.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(" + InitialAdminProvisioner.ADVISORY_LOCK_KEY + ")");
            int holderPid = currentPid(statement);

            List<Future<?>> starts = new ArrayList<>();
            for (int expectedWaiters = 1; expectedWaiters <= 2; expectedWaiters++) {
                starts.add(pool.submit(() -> startAndClose(database, ADMIN_EMAIL_INPUT, ADMIN_PASSWORD)));
                assertThat(awaitWaitersOnAdvisoryLock(database, holderPid, expectedWaiters))
                        .as("instancias esperando el bloqueo del aprovisionamiento")
                        .isEqualTo(expectedWaiters);
            }

            statement.execute("SELECT pg_advisory_unlock(" + InitialAdminProvisioner.ADVISORY_LOCK_KEY + ")");
            for (Future<?> start : starts) {
                start.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        JdbcTemplate jdbc = IdentidadLauncher.jdbc(database);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isEqualTo(1);
        assertThat(adminCount(jdbc)).isEqualTo(1);
        assertThat(output).contains("Administrador inicial creado", "Aprovisionamiento del Administrador inicial omitido");
        assertNoSecretsLogged(output);
    }

    // ---------------------------------------------------------------- arranque web real

    /**
     * Arranque web real: cuando el servidor queda escuchando (WebServerInitializedEvent) el Administrador
     * ya existe en la base; después, por HTTP, inicia sesión y usa la búsqueda administrativa.
     */
    @Test
    void conServidorWebElAprovisionamientoTerminaAntesDeAceptarPedidos(CapturedOutput output) throws Exception {
        String database = IdentidadLauncher.createDatabase();
        AtomicReference<Integer> adminsWhenServerStarted = new AtomicReference<>();
        ApplicationListener<ApplicationEvent> listener = event -> {
            if (event instanceof WebServerInitializedEvent) {
                adminsWhenServerStarted.set(adminCount(IdentidadLauncher.jdbc(database)));
            }
        };

        try (ConfigurableApplicationContext context = IdentidadLauncher.start(IdentidadLauncher.defaults(database),
                adminVariables(ADMIN_EMAIL_INPUT, ADMIN_PASSWORD), WebApplicationType.SERVLET, listener)) {
            assertThat(adminsWhenServerStarted.get()).as("Administradores al abrir el puerto").isEqualTo(1);

            String baseUrl = "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
            HttpClient http = HttpClient.newHttpClient();

            HttpResponse<String> login = postJson(http, baseUrl + "/api/v1/auth/login",
                    Map.of("email", ADMIN_EMAIL_INPUT, "password", ADMIN_PASSWORD));
            assertThat(login.statusCode()).isEqualTo(200);
            String token = objectMapper.readTree(login.body()).get("accessToken").asText();

            assertThat(postJson(http, baseUrl + "/api/v1/auth/register",
                    Map.of("email", "cliente@example.test", "password", "clave-del-cliente")).statusCode())
                    .isEqualTo(201);

            HttpResponse<String> search = http.send(HttpRequest.newBuilder(
                            URI.create(baseUrl + "/api/v1/users?email=cliente%40example.test"))
                    .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(search.statusCode()).isEqualTo(200);
            JsonNode client = objectMapper.readTree(search.body());
            assertThat(client.get("email").asText()).isEqualTo("cliente@example.test");
        }
        assertNoSecretsLogged(output);
    }

    /** Arranque web real con conflicto: el servidor nunca llega a escuchar en el puerto configurado. */
    @Test
    void conServidorWebUnConflictoImpideAbrirElPuerto(CapturedOutput output) throws Exception {
        String database = IdentidadLauncher.createDatabase();
        IdentidadLauncher.migrate(database);
        UUID clientId = UUID.randomUUID();
        JdbcTemplate jdbc = IdentidadLauncher.jdbc(database);
        jdbc.update("INSERT INTO users (id, email, password_hash) VALUES (?, ?, ?)",
                clientId, ADMIN_EMAIL, bcrypt.encode("clave-del-cliente"));
        jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'CLIENTE')", clientId);

        int port = freePort();
        AtomicReference<Boolean> serverStarted = new AtomicReference<>(false);
        ApplicationListener<ApplicationEvent> listener = event -> {
            if (event instanceof WebServerInitializedEvent) {
                serverStarted.set(true);
            }
        };
        Map<String, String> properties = IdentidadLauncher.defaults(database);
        properties.put("server.port", String.valueOf(port));

        assertThatThrownBy(() -> IdentidadLauncher.start(properties, adminVariables(ADMIN_EMAIL_INPUT, ADMIN_PASSWORD),
                WebApplicationType.SERVLET, listener).close())
                .extracting(InitialAdminProvisioningTest::mostSpecificCause, InstanceOfAssertFactories.THROWABLE)
                .isInstanceOf(InitialAdminConfigurationException.class);

        assertThat(serverStarted.get()).as("el servidor web llegó a iniciarse").isFalse();
        assertThatThrownBy(() -> new Socket("localhost", port).close()).isInstanceOf(ConnectException.class);
        assertThat(roles(jdbc, clientId)).containsExactly("CLIENTE");
        assertNoSecretsLogged(output);
    }

    // ---------------------------------------------------------------- variables con ${…}

    /**
     * Regresión: Identidad arranca en un proceso aparte, con servidor web y con INITIAL_ADMIN_* como
     * variables de entorno reales del sistema operativo, igual que en producción. Una contraseña que
     * contiene ${…} se usa literal: no se interpola (${x:y}) ni rompe el arranque con un error que la
     * incluya (${NO_EXISTE}). BCrypt valida la contraseña original y el inicio de sesión funciona con ella.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Literal-${NO_EXISTE}-9x", "Literal-${x:y}-9x"})
    void contrasenaConMarcadoresDesdeVariablesDeEntornoSeUsaLiteral(String password) throws Exception {
        String database = IdentidadLauncher.createDatabase();
        String processOutput;
        try (IdentidadProcess identidad = IdentidadLauncher.startProcess(database,
                adminVariables(ADMIN_EMAIL_INPUT, password))) {
            HttpResponse<String> login = postJson(HttpClient.newHttpClient(),
                    "http://localhost:" + identidad.port() + "/api/v1/auth/login",
                    Map.of("email", ADMIN_EMAIL_INPUT, "password", password));
            assertThat(login.statusCode()).as("inicio de sesión con la contraseña literal").isEqualTo(200);
            identidad.close();
            processOutput = identidad.output();
        }

        JdbcTemplate jdbc = IdentidadLauncher.jdbc(database);
        List<Map<String, Object>> users = jdbc.queryForList("SELECT id, email, password_hash FROM users");
        assertThat(users).hasSize(1);
        assertThat(users.get(0).get("email")).isEqualTo(ADMIN_EMAIL);
        assertThat(bcrypt.matches(password, (String) users.get(0).get("password_hash")))
                .as("BCrypt valida la contraseña literal original").isTrue();
        assertThat(roles(jdbc, (UUID) users.get(0).get("id"))).containsExactly("ADMINISTRADOR");

        assertThat(processOutput).contains("Administrador inicial creado");
        assertNoSecrets(processOutput, password);
    }

    // ---------------------------------------------------------------- utilidades

    /** Causa más interna; si no hay ninguna, la propia excepción (Spring Boot relanza sin envolver). */
    private static Throwable mostSpecificCause(Throwable thrown) {
        return NestedExceptionUtils.getMostSpecificCause(thrown);
    }

    private void startAndClose(String database, String email, String password) {
        IdentidadLauncher.start(IdentidadLauncher.defaults(database), adminVariables(email, password),
                WebApplicationType.SERVLET).close();
    }

    private void assertStartupRejected(String database, String email, String password, String expectedMessage) {
        assertThatThrownBy(() -> startAndClose(database, email, password))
                .extracting(InitialAdminProvisioningTest::mostSpecificCause, InstanceOfAssertFactories.THROWABLE)
                .isInstanceOf(InitialAdminConfigurationException.class)
                .hasMessageContaining(expectedMessage)
                .satisfies(cause -> assertNoSecrets(cause.getMessage(), ADMIN_PASSWORD));
    }

    /** Variables INITIAL_ADMIN_*; un valor {@code null} deja la variable sin definir. */
    private static Map<String, String> adminVariables(String email, String password) {
        Map<String, String> variables = new HashMap<>();
        variables.put("INITIAL_ADMIN_EMAIL", email);
        variables.put("INITIAL_ADMIN_PASSWORD", password);
        return variables;
    }

    private static void assertNoSecretsLogged(CapturedOutput output) {
        assertNoSecrets(output.getAll(), ADMIN_PASSWORD);
    }

    /** La contraseña indicada, el correo (en cualquier combinación de mayúsculas) y la clave privada no aparecen. */
    private static void assertNoSecrets(String text, String password) {
        assertThat(text)
                .doesNotContain(password)
                .doesNotContainIgnoringCase(ADMIN_EMAIL)
                .doesNotContain("BEGIN PRIVATE KEY");
    }

    private static List<Map<String, Object>> snapshot(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT u.id, u.email, u.password_hash, r.role FROM users u "
                + "JOIN user_roles r ON r.user_id = u.id ORDER BY u.email, r.role");
    }

    private static List<String> roles(JdbcTemplate jdbc, UUID userId) {
        return jdbc.queryForList("SELECT role FROM user_roles WHERE user_id = ? ORDER BY role", String.class, userId);
    }

    private static int adminCount(JdbcTemplate jdbc) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_roles WHERE role = 'ADMINISTRADOR'", Integer.class);
        return count == null ? 0 : count;
    }

    private static int userCountIfMigrated(String database) {
        JdbcTemplate jdbc = IdentidadLauncher.jdbc(database);
        Boolean migrated = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'users')", Boolean.class);
        return Boolean.TRUE.equals(migrated) ? jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class) : 0;
    }

    /** Espera, con límite, a que {@code expected} backends esperen el bloqueo consultivo retenido por la prueba. */
    private static int awaitWaitersOnAdvisoryLock(String database, int holderPid, int expected)
            throws InterruptedException {
        JdbcTemplate jdbc = IdentidadLauncher.jdbc(database);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        int waiters = 0;
        while (System.nanoTime() < deadline) {
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM pg_stat_activity "
                            + "WHERE datname = ? AND wait_event_type = 'Lock' AND wait_event = 'advisory' "
                            + "AND ? = ANY(pg_blocking_pids(pid))",
                    Integer.class, database, holderPid);
            waiters = count == null ? 0 : count;
            if (waiters >= expected) {
                return waiters;
            }
            Thread.sleep(50);
        }
        return waiters;
    }

    private static int currentPid(Statement statement) throws Exception {
        try (var result = statement.executeQuery("SELECT pg_backend_pid()")) {
            result.next();
            return result.getInt(1);
        }
    }

    private HttpResponse<String> postJson(HttpClient http, String url, Map<String, String> body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static String postgresUser() {
        return IdentidadLauncher.postgresUser();
    }

    private static String postgresPassword() {
        return IdentidadLauncher.postgresPassword();
    }
}
