package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ticketera.bitacora.support.AbstractIntegrationTest;
import com.ticketera.bitacora.support.TestJwt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.RabbitMQContainer;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * B1, etapa 1, con PostgreSQL y RabbitMQ reales: con {@code audit.outbox.statement-timeout}, un {@code INSERT} de la
 * outbox bloqueado por un lock real lo cancela PostgreSQL (SQLState 57014). Mientras el lock sigue tomado no queda
 * ninguna inserción de la aplicación esperando y, al liberarlo, no aparece una fila tardía. Por HTTP, INICIADA y
 * CIERRE llegan por el respaldo directo y la respuesta se conserva.
 *
 * <p>El lock lo toma otra conexión, fuera del pool de la aplicación, insertando sin confirmar la misma clave única
 * ({@code correlation_id}, {@code event_type}): el {@code INSERT} de la aplicación espera a esa transacción. Solo
 * afecta a esa clave, no a la tabla. Al terminar, esa transacción se revierte, de modo que una inserción que siguiera
 * viva se completaría y dejaría la fila.
 */
@TestPropertySource(properties = "audit.outbox.statement-timeout=300ms")
@DirtiesContext
class AuditOutboxStatementTimeoutTest extends AbstractIntegrationTest {

    private static final long TIMEOUT_MS = 300;
    private static final String QUEUE = AuditTestTopology.EVENTS_QUEUE;
    private static final String QUERY_CANCELED = "57014";

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    @MockitoSpyBean
    private AuditOutboxWriter outboxWriter;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RabbitAdmin rabbitAdmin;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<Connection> blockers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        rabbitAdmin.initialize();
        rabbitAdmin.purgeQueue(QUEUE, false);
        jdbcTemplate.update("DELETE FROM audit_outbox");
    }

    @AfterEach
    void tearDown() throws SQLException {
        reset(outboxWriter);
        for (Connection blocker : blockers) {
            blocker.close();
        }
    }

    @Test
    void elInsertBloqueadoLoCancelaPostgresYNoDejaFilaTardia() throws Exception {
        String correlationId = UUID.randomUUID().toString();
        Connection blocker = lock(correlationId, AuditEvents.STARTED);

        long start = System.nanoTime();
        Throwable failure = catchThrowable(() -> outboxWriter.insert(correlationId, AuditEvents.STARTED, "{}"));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(sqlState(failure)).as("cancelada por PostgreSQL").isEqualTo(QUERY_CANCELED);
        assertThat(elapsedMs).as("esperó el lock hasta el límite y no más").isBetween(TIMEOUT_MS, 5_000L);
        assertThat(waitingOutboxInserts()).as("con el lock tomado, ninguna inserción sigue esperando").isZero();

        blocker.rollback();
        assertNoLateRow(correlationId);

        outboxWriter.insert(correlationId, AuditEvents.STARTED, "{}");
        assertThat(outboxRows(correlationId)).as("sin lock, el límite no impide la inserción").isEqualTo(1);
    }

    @Test
    void porHttpInicioYCierreLleganPorElRespaldoYLaRespuestaSeConserva() throws Exception {
        MvcResult reference = mockMvc.perform(search()).andReturn();
        jdbcTemplate.update("DELETE FROM audit_outbox");
        rabbitAdmin.purgeQueue(QUEUE, false);

        // Al recibir cada evento, toma un lock real sobre su clave antes del INSERT y registra cómo terminó.
        Map<String, String> sqlStates = new ConcurrentHashMap<>();
        List<String> correlationIds = new ArrayList<>();
        doAnswer(invocation -> {
            String correlationId = invocation.getArgument(0);
            String eventType = invocation.getArgument(1);
            correlationIds.add(correlationId);
            lock(correlationId, eventType);
            try {
                return invocation.callRealMethod();
            } catch (RuntimeException exception) {
                sqlStates.put(eventType, String.valueOf(sqlState(exception)));
                throw exception;
            }
        }).when(outboxWriter).insert(anyString(), anyString(), anyString());

        MvcResult result = mockMvc.perform(search()).andReturn();

        assertThat(result.getResponse().getStatus()).as("respuesta sin cambios")
                .isEqualTo(reference.getResponse().getStatus());
        assertThat(bodyWithoutCorrelationId(result)).isEqualTo(bodyWithoutCorrelationId(reference));
        assertThat(sqlStates).containsExactlyInAnyOrderEntriesOf(
                Map.of(AuditEvents.STARTED, QUERY_CANCELED, AuditEvents.CLOSED, QUERY_CANCELED));
        assertThat(waitingOutboxInserts()).as("con los locks tomados, ninguna inserción sigue esperando").isZero();

        String correlationId = correlationIds.get(0);
        assertThat(correlationIds).containsOnly(correlationId);
        JsonNode started = receive();
        JsonNode closed = receive();
        assertThat(started.get("eventType").asText()).isEqualTo(AuditEvents.STARTED);
        assertThat(closed.get("eventType").asText()).isEqualTo(AuditEvents.CLOSED);
        assertThat(started.get("correlationId").asText()).isEqualTo(correlationId);
        assertThat(closed.get("correlationId").asText()).isEqualTo(correlationId);
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(result.getResponse().getStatus());

        for (Connection blocker : blockers) {
            blocker.rollback();
        }
        assertNoLateRow(correlationId);
    }

    private MockHttpServletRequestBuilder search() {
        return get("/api/v1/admin/audit-logs").param("page", "1").param("size", "20").param("service", "sales")
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.valid("admin-001", "ADMINISTRADOR")));
    }

    /** Inserta sin confirmar la misma clave única desde una conexión fuera del pool y deja la transacción abierta. */
    private Connection lock(String correlationId, String eventType) throws SQLException {
        Connection blocker = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword());
        blockers.add(blocker);
        blocker.setAutoCommit(false);
        try (PreparedStatement insert = blocker.prepareStatement(
                "INSERT INTO audit_outbox (correlation_id, event_type, event_payload) VALUES (?, ?, '{}')")) {
            insert.setString(1, correlationId);
            insert.setString(2, eventType);
            insert.executeUpdate();
        }
        return blocker;
    }

    /** Inserciones en la outbox activas o esperando un lock, sin contar las conexiones que bloquean. */
    private int waitingOutboxInserts() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM pg_stat_activity WHERE pid <> pg_backend_pid() "
                + "AND (state = 'active' OR wait_event_type = 'Lock') AND query LIKE 'INSERT INTO audit_outbox%'",
                Integer.class);
    }

    private int outboxRows(String correlationId) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_outbox WHERE correlation_id = ?",
                Integer.class, correlationId);
    }

    /** Revertido el lock, una inserción que siguiera viva se completaría enseguida. */
    private void assertNoLateRow(String correlationId) {
        await().during(Duration.ofMillis(800)).atMost(Duration.ofSeconds(2))
                .until(() -> outboxRows(correlationId) == 0);
    }

    private JsonNode receive() throws Exception {
        Message message = rabbitTemplate.receive(QUEUE, 5000);
        assertThat(message).as("evento publicado por el respaldo").isNotNull();
        return objectMapper.readTree(message.getBody());
    }

    private JsonNode bodyWithoutCorrelationId(MvcResult result) throws Exception {
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        if (body instanceof ObjectNode object) {
            object.remove("correlationId");
        }
        return body;
    }

    private static String sqlState(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
