package com.ticketera.identidad.audit;

import com.ticketera.identidad.support.AbstractIntegrationTest;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import javax.sql.DataSource;
import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * B1, lectura de red de PostgreSQL ({@code socketTimeout} de pgjdbc), variante directa sobre el pool, sin falla de
 * red: el servidor tarda ({@code pg_sleep}) más que el límite del socket del cliente, activado solo en esta prueba
 * ({@code socketTimeout=1} s, pool de una conexión, sin {@code statement_timeout}). El cliente falla cerca de 1 s
 * con SQLState 08006; el backend sigue ejecutando la sentencia porque el servidor no la cancela; Hikari descarta la
 * conexión rota y entrega otra utilizable, con otro backend.
 */
@DirtiesContext
@TestPropertySource(properties = {"spring.datasource.hikari.data-source-properties.socketTimeout=1",
        "spring.datasource.hikari.maximum-pool-size=1", "spring.datasource.hikari.minimum-idle=1"})
class RequestBudgetSocketTimeoutTest extends AbstractIntegrationTest {

    private static final long SOCKET_LIMIT_MILLIS = 1_000;
    private static final long SLACK_MILLIS = 2_000;
    private static final int SERVER_SLEEP_SECONDS = 5;
    private static final String SLEEP = "SELECT pg_sleep(" + SERVER_SLEEP_SECONDS + ")";

    /** Estado de un backend en {@code pg_stat_activity}. */
    record Backend(String state, String waitEvent, String query) {
    }

    @Autowired
    private DataSource dataSource;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Connection watch;

    @AfterEach
    void tearDown() throws SQLException {
        executor.shutdownNow();
        if (watch != null) {
            watch.close();
        }
    }

    @Test
    @Timeout(60)
    void elSocketDelClienteVenceElServidorSigueYElPoolEntregaOtraConexionUtilizable() throws Exception {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        HikariPoolMXBean pool = hikari.getHikariPoolMXBean();
        assertThat(hikari.getMaximumPoolSize()).as("pool de una sola conexión").isEqualTo(1);
        assertThat(hikari.getDataSourceProperties().getProperty("socketTimeout")).isEqualTo("1");
        watch = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

        int before;
        String statementTimeout;
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            before = intValue(statement, "SELECT pg_backend_pid()");
            try (ResultSet rows = statement.executeQuery("SHOW statement_timeout")) {
                rows.next();
                statementTimeout = rows.getString(1);
            }
        }
        assertThat(statementTimeout).as("sin statement_timeout: la cancelación no puede venir del servidor")
                .isEqualTo("0");

        Future<Object[]> attempt = executor.submit(() -> {
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement()) {
                int pid = intValue(statement, "SELECT pg_backend_pid()");
                long start = System.nanoTime();
                try {
                    statement.executeQuery(SLEEP).close();
                    return new Object[] {pid, RequestBudgetSupport.elapsedMillis(start), null};
                } catch (SQLException exception) {
                    return new Object[] {pid, RequestBudgetSupport.elapsedMillis(start), exception};
                }
            }
        });

        Backend during = await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(20))
                .until(() -> backend(before), found -> found.isPresent()
                        && found.get().query().startsWith(SLEEP)).orElseThrow();
        Object[] outcome = attempt.get(20, TimeUnit.SECONDS);
        int usedPid = (int) outcome[0];
        long elapsed = (long) outcome[1];
        SQLException failure = (SQLException) outcome[2];
        Optional<Backend> afterFailure = backend(before);

        assertThat(usedPid).as("la sentencia usó la única conexión del pool").isEqualTo(before);
        assertThat(during.state()).as("el backend ejecutaba la espera inducida").isEqualTo("active");
        assertThat(during.waitEvent()).isEqualTo("PgSleep");
        assertThat((Throwable) failure).as("el cliente falló").isNotNull();
        assertThat(failure.getSQLState()).as("error de E/S del cliente, no cancelación (57014)").isEqualTo("08006");
        assertThat(hasCause(failure, SocketTimeoutException.class)).as("venció el socket del cliente").isTrue();
        assertThat(elapsed).isBetween(SOCKET_LIMIT_MILLIS, SOCKET_LIMIT_MILLIS + SLACK_MILLIS);
        assertThat(afterFailure).as("el servidor no canceló la sentencia: el backend sigue en pg_sleep")
                .hasValueSatisfying(backend -> {
                    assertThat(backend.state()).isEqualTo("active");
                    assertThat(backend.query()).startsWith(SLEEP);
                });

        int after;
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            after = intValue(statement, "SELECT pg_backend_pid()");
            assertThat(intValue(statement, "SELECT 1")).as("la conexión nueva es utilizable").isEqualTo(1);
        }
        assertThat(after).as("Hikari descartó la conexión rota y entregó otra").isNotEqualTo(before);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(pool.getTotalConnections()).as("una sola conexión física").isEqualTo(1);
            assertThat(pool.getActiveConnections()).isZero();
        });
        long serverStart = System.nanoTime();
        await().atMost(Duration.ofSeconds(SERVER_SLEEP_SECONDS + 10)).pollInterval(Duration.ofMillis(100))
                .until(() -> backend(before).isEmpty());
        long backendGoneMillis = RequestBudgetSupport.elapsedMillis(serverStart);

        RequestBudgetSupport.report("lectura del socket con el servidor demorado (pg_sleep " + SERVER_SLEEP_SECONDS
                        + " s), pool de una conexión",
                "socketTimeout 1 s de pgjdbc (solo en la prueba); statement_timeout " + statementTimeout
                        + " (sin límite)",
                "pid " + before + " en " + during.waitEvent() + "; cliente " + elapsed + " ms, SQLState "
                        + failure.getSQLState() + " (" + SocketTimeoutException.class.getSimpleName()
                        + "); backend " + before + " seguía " + afterFailure.map(Backend::state).orElse("ausente")
                        + " después de la falla y desapareció " + backendGoneMillis
                        + " ms después de obtener la conexión nueva; pool: pid nuevo " + after
                        + ", SELECT 1 correcto, 1 conexión total",
                "límite configurado solo en prueba y verificado; el pool entrega una conexión utilizable");
    }

    private Optional<Backend> backend(int pid) throws SQLException {
        try (PreparedStatement statement = watch.prepareStatement(
                "SELECT state, wait_event, query FROM pg_stat_activity WHERE pid = ?")) {
            statement.setInt(1, pid);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next()
                        ? Optional.of(new Backend(rows.getString(1), rows.getString(2), rows.getString(3)))
                        : Optional.empty();
            }
        }
    }

    private static int intValue(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getInt(1);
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
