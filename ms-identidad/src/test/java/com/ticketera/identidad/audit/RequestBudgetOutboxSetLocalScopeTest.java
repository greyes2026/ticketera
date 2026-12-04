package com.ticketera.identidad.audit;

import com.ticketera.identidad.support.AbstractIntegrationTest;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/**
 * B1, etapa 2c.2b, límites activados solo en esta prueba, con un pool de una sola conexión: {@code statement_timeout}
 * de sesión de 1 s y {@code audit.outbox.statement-timeout=3s}. Dentro de la transacción de la outbox, justo después
 * de su {@code SET LOCAL}, se lee {@code SHOW statement_timeout} y {@code pg_backend_pid()} en la misma conexión; al
 * terminar la transacción (COMMIT o ROLLBACK), la conexión física reutilizada vuelve al valor de sesión.
 */
@DirtiesContext
@TestPropertySource(properties = {"audit.outbox.statement-timeout=3s",
        "spring.datasource.hikari.connection-init-sql=SET statement_timeout = 1000",
        "spring.datasource.hikari.maximum-pool-size=1", "spring.datasource.hikari.minimum-idle=1"})
class RequestBudgetOutboxSetLocalScopeTest extends AbstractIntegrationTest {

    private static final String SESSION_VALUE = "1s";
    private static final String OUTBOX_VALUE = "3s";

    /** Valor de {@code statement_timeout} y backend de PostgreSQL vistos en una conexión. */
    record Session(int pid, String statementTimeout) {
    }

    @MockitoSpyBean
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AuditOutboxWriter outboxWriter;

    @Autowired
    private DataSource dataSource;

    private final List<Session> insideOutbox = new CopyOnWriteArrayList<>();
    private final String correlationId = UUID.randomUUID().toString();

    @AfterEach
    void tearDown() {
        reset(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM audit_outbox WHERE correlation_id = ?", correlationId);
    }

    @Test
    @Timeout(60)
    void elSetLocalDeLaOutboxNoSeFiltraAlReutilizarLaConexion() throws Exception {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        assertThat(hikari.getMaximumPoolSize()).as("pool de una sola conexión").isEqualTo(1);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            // Misma transacción y conexión que el INSERT que sigue.
            insideOutbox.add(new Session(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class),
                    jdbcTemplate.queryForObject("SHOW statement_timeout", String.class)));
            return null;
        }).when(jdbcTemplate).execute(startsWith("SET LOCAL statement_timeout"));

        Session before = session();
        outboxWriter.insert(correlationId, AuditEvents.STARTED, "{}");
        Session afterCommit = session();
        assertThatThrownBy(() -> outboxWriter.insert(correlationId, AuditEvents.STARTED, "{}"))
                .as("la misma clave fuerza el ROLLBACK de la transacción de la outbox")
                .isInstanceOf(DuplicateKeyException.class);
        Session afterRollback = session();

        assertThat(before.statementTimeout()).as("valor de sesión antes").isEqualTo(SESSION_VALUE);
        assertThat(insideOutbox).as("dentro de cada transacción de la outbox").hasSize(2)
                .allSatisfy(inside -> {
                    assertThat(inside.statementTimeout()).isEqualTo(OUTBOX_VALUE);
                    assertThat(inside.pid()).as("misma conexión física").isEqualTo(before.pid());
                });
        assertThat(afterCommit).as("después del COMMIT").isEqualTo(new Session(before.pid(), SESSION_VALUE));
        assertThat(afterRollback).as("después del ROLLBACK").isEqualTo(new Session(before.pid(), SESSION_VALUE));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM audit_outbox WHERE correlation_id = ?",
                Integer.class, correlationId)).as("el COMMIT quedó y el ROLLBACK no agregó filas").isEqualTo(1);
        assertThat(hikari.getHikariPoolMXBean().getTotalConnections()).as("una sola conexión física").isEqualTo(1);

        RequestBudgetSupport.report("SET LOCAL de la outbox con pool de una conexión",
                "statement_timeout de sesión 1 s y audit.outbox.statement-timeout 3 s (solo en la prueba)",
                "antes " + before + "; dentro del COMMIT " + insideOutbox.get(0) + "; después del COMMIT "
                        + afterCommit + "; dentro del ROLLBACK " + insideOutbox.get(1) + "; después del ROLLBACK "
                        + afterRollback,
                "SET LOCAL no se filtra a la conexión reutilizada: verificado");
    }

    /** Lee el valor de sesión y el backend en una conexión tomada del pool, fuera de cualquier transacción. */
    private Session session() throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            String value;
            try (ResultSet rows = statement.executeQuery("SHOW statement_timeout")) {
                rows.next();
                value = rows.getString(1);
            }
            try (ResultSet rows = statement.executeQuery("SELECT pg_backend_pid()")) {
                rows.next();
                return new Session(rows.getInt(1), value);
            }
        }
    }
}
