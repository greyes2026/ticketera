package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.bitacora.audit.AuditOutboxRows.Row;
import com.ticketera.bitacora.audit.IncompleteRequestFinder.IncompleteRequest;
import com.ticketera.bitacora.support.AbstractIntegrationTest;
import com.ticketera.bitacora.support.TestJwt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.RabbitMQContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Tarea 4.4, circuito completo con PostgreSQL y RabbitMQ reales: si el {@code CIERRE} no puede registrarse ni
 * publicarse, la respuesta funcional no cambia; la {@code INICIADA} se centraliza y, al superar el umbral, queda
 * identificable como incompleta; si el {@code CIERRE} llega después, deja de serlo. El retransmisor se invoca
 * directamente y el paso del tiempo se simula consultando un instante posterior, sin {@code sleep}.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {"audit.consumer.enabled=true", "audit.direct-publish.confirm-timeout=2s"})
class IncompleteClosureIntegrationTest extends AbstractIntegrationTest {

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    private static final String PATH = "/api/v1/admin/audit-logs";
    private static final String ADMIN = TestJwt.bearer(TestJwt.valid("admin-001", "ADMINISTRADOR"));

    @MockitoSpyBean
    private AuditOutboxWriter outboxWriter;

    @Autowired
    private AuditOutboxRelay relay;

    @Autowired
    private IncompleteRequestFinder finder;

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

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM audit_logs");
        jdbcTemplate.update("DELETE FROM audit_outbox");
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
    }

    @AfterEach
    void tearDown() {
        reset(outboxWriter);
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
    }

    @Test
    void sinCierreLaRespuestaNoCambiaYElInicioQuedaIdentificableComoIncompleto(CapturedOutput output)
            throws Exception {
        // Referencia: la misma consulta con la auditoría funcionando.
        MvcResult reference = mockMvc.perform(query().param("service", "sales")).andReturn();
        assertThat(reference.getResponse().getStatus()).isEqualTo(200);
        JsonNode expectedBody = body(reference);
        jdbcTemplate.update("DELETE FROM audit_outbox");

        // Fallan la outbox del CIERRE y su publicación directa (audit.events sin ruta).
        doThrow(new DataAccessResourceFailureException("outbox no disponible (simulado)"))
                .when(outboxWriter).insert(anyString(), eq(AuditEvents.CLOSED), anyString());
        rabbitAdmin.removeBinding(AuditTestTopology.eventsBinding());

        MvcResult result = mockMvc.perform(query().param("service", "sales")).andReturn();

        assertThat(result.getResponse().getStatus()).as("respuesta funcional sin cambios").isEqualTo(200);
        assertThat(body(result)).isEqualTo(expectedBody);
        assertThat(output.getAll()).contains("se conserva la respuesta");
        List<Row> rows = AuditOutboxRows.read(jdbcTemplate, objectMapper);
        assertThat(rows).extracting(Row::eventType).containsExactly("INICIADA");
        String correlationId = rows.get(0).correlationId();

        // La INICIADA se centraliza en Bitácora; el CIERRE no existe.
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        assertThat(relay.relayDue()).isEqualTo(1);
        await().atMost(Duration.ofSeconds(10)).until(() -> eventTypes(correlationId).contains("INICIADA"));
        assertThat(eventTypes(correlationId)).containsExactly("INICIADA");

        // Dentro del umbral todavía no es incompleta; al superarlo, sí.
        OffsetDateTime now = finder.databaseNow();
        assertThat(ids(finder.findIncomplete(now))).doesNotContain(correlationId);
        OffsetDateTime afterThreshold = now.plus(finder.threshold()).plusSeconds(1);
        List<IncompleteRequest> incomplete = finder.findIncomplete(afterThreshold).stream()
                .filter(request -> request.correlationId().equals(correlationId)).toList();
        assertThat(incomplete).hasSize(1);
        assertThat(incomplete.get(0).service()).isEqualTo("audit");
        assertThat(incomplete.get(0).method()).isEqualTo("GET");
        assertThat(incomplete.get(0).path()).isEqualTo(PATH);

        // La consulta administrativa sigue mostrando el inicio.
        JsonNode found = body(mockMvc.perform(query().param("correlationId", correlationId)).andReturn());
        assertThat(found.get("totalElements").asLong()).isEqualTo(1);
        assertThat(found.get("content").get(0).get("eventType").asText()).isEqualTo("INICIADA");

        // Si el CIERRE llega tarde, deja de ser incompleta.
        sendClosed(correlationId);
        await().atMost(Duration.ofSeconds(10)).until(() -> eventTypes(correlationId).size() == 2);
        assertThat(ids(finder.findIncomplete(afterThreshold))).doesNotContain(correlationId);
    }

    private MockHttpServletRequestBuilder query() {
        return get(PATH).header(HttpHeaders.AUTHORIZATION, ADMIN).param("page", "1").param("size", "20");
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private List<String> eventTypes(String correlationId) {
        return jdbcTemplate.queryForList("SELECT event_type FROM audit_logs WHERE correlation_id = ?", String.class,
                correlationId);
    }

    private static List<String> ids(List<IncompleteRequest> requests) {
        return requests.stream().map(IncompleteRequest::correlationId).toList();
    }

    private void sendClosed(String correlationId) throws Exception {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("correlationId", correlationId);
        event.put("parentCorrelationId", null);
        event.put("eventType", "CIERRE");
        event.put("service", "audit");
        event.put("occurredAt", OffsetDateTime.now(AuditEvents.OFFSET).toString());
        event.put("userId", "admin-001");
        event.put("roles", List.of("ADMINISTRADOR"));
        event.put("authenticationResult", "AUTHENTICATED");
        event.put("httpStatus", 200);
        event.put("durationMs", 5);
        rabbitTemplate.send(AuditTestTopology.EVENTS_EXCHANGE, AuditTestTopology.EVENTS_ROUTING_KEY,
                MessageBuilder.withBody(objectMapper.writeValueAsBytes(event))
                        .setContentType("application/json")
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                        .build());
    }
}
