package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.bitacora.audit.AuditOutboxRows.Row;
import com.ticketera.bitacora.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.RabbitMQContainer;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Tarea 4.1 en Bitácora: respaldo de publicación directa con confirmación cuando falla la outbox local, 503 sin
 * autenticar si INICIADA no puede registrarse, y conservación de la respuesta si falla CIERRE.
 * <p>La prueba vuelve a declarar {@code ticketera.audit} → {@code audit.events} (con los mismos argumentos que
 * {@link AuditTopologyConfig}) para restaurar la ruta que algunos casos eliminan.
 */
@ExtendWith(OutputCaptureExtension.class)
@Import(RequestProbe.class)
class HttpAuditFallbackTest extends AbstractIntegrationTest {

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    private static final String QUEUE = "audit.events";
    private static final DirectExchange EXCHANGE = new DirectExchange(AuditDirectPublisher.EXCHANGE, true, false);
    private static final Binding BINDING =
            BindingBuilder.bind(new Queue(QUEUE, true)).to(EXCHANGE).with(AuditDirectPublisher.ROUTING_KEY);
    private static final String FAKE_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.firma-falsa";

    @MockitoSpyBean
    private AuditOutboxWriter outboxWriter;

    @MockitoSpyBean
    private AuditEvents auditEvents;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private RabbitAdmin rabbitAdmin;

    @BeforeEach
    void setUp() {
        rabbitAdmin.declareExchange(EXCHANGE);
        rabbitAdmin.declareQueue(new Queue(QUEUE, true));
        rabbitAdmin.declareBinding(BINDING);
        rabbitAdmin.purgeQueue(QUEUE, false);
        jdbcTemplate.update("DELETE FROM audit_outbox");
        RequestProbe.reset();
    }

    @AfterEach
    void tearDown() {
        reset(outboxWriter, auditEvents);
        // Algunas pruebas eliminan el exchange (broker sin topología): se restablece completo.
        rabbitAdmin.declareExchange(EXCHANGE);
        rabbitAdmin.declareQueue(new Queue(QUEUE, true));
        rabbitAdmin.declareBinding(BINDING);
    }

    @Test
    void brokerSinTopologiaDeAuditoriaResponde503SinEsperarElTimeoutDeConfirmacion() throws Exception {
        // RabbitMQ recién levantado: nadie declaró ticketera.audit. La publicación directa no puede entregarse.
        failOutboxFor(AuditEvents.STARTED);
        rabbitAdmin.deleteExchange(AuditDirectPublisher.EXCHANGE);

        long start = System.nanoTime();
        MvcResult result = mockMvc.perform(get("/api/v1/admin/audit-logs")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + FAKE_TOKEN)).andReturn();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertServiceUnavailable(result);
        assertThat(elapsedMs).as("el cierre del canal resuelve la confirmación antes del timeout de 5 s")
                .isLessThan(5_000);
        assertThat(RequestProbe.REACHED.get()).as("no llega a la seguridad").isZero();
        assertThat(rows()).as("sin INICIADA no se emite CIERRE").isEmpty();
    }

    @Test
    void brokerSinTopologiaDeAuditoriaConservaLaRespuestaSiFallaElCierre(CapturedOutput output) throws Exception {
        failOutboxFor(AuditEvents.CLOSED);
        rabbitAdmin.deleteExchange(AuditDirectPublisher.EXCHANGE);

        mockMvc.perform(get("/api/v1/admin/audit-logs")).andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());

        assertThat(rows()).extracting(Row::eventType).containsExactly("INICIADA");
        assertThat(output.getAll()).contains("se conserva la respuesta");
    }

    @Test
    void fallaRealDeLaOutboxPublicaDirectoUnMensajePersistenteQueEsperaSinConsumidor() throws Exception {
        // Sin espías: la tabla no existe y JdbcTemplate lanza la excepción real de Spring.
        jdbcTemplate.execute("ALTER TABLE audit_outbox RENAME TO audit_outbox_fuera_de_servicio");
        try {
            mockMvc.perform(get("/api/v1/admin/audit-logs")).andExpect(
                    org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        } finally {
            jdbcTemplate.execute("ALTER TABLE audit_outbox_fuera_de_servicio RENAME TO audit_outbox");
        }

        assertThat(RequestProbe.REACHED.get()).as("la solicitud continúa").isEqualTo(1);
        Message started = rabbitTemplate.receive(QUEUE, 5000);
        Message closed = rabbitTemplate.receive(QUEUE, 5000);
        assertThat(started).isNotNull();
        assertThat(closed).isNotNull();
        assertThat(rabbitTemplate.receive(QUEUE, 200)).isNull();
        for (Message message : List.of(started, closed)) {
            assertThat(message.getMessageProperties().getReceivedDeliveryMode())
                    .as("persistente en la cola durable mientras no haya consumidor")
                    .isEqualTo(org.springframework.amqp.core.MessageDeliveryMode.PERSISTENT);
        }
        JsonNode startedEvent = objectMapper.readTree(new String(started.getBody(), StandardCharsets.UTF_8));
        JsonNode closedEvent = objectMapper.readTree(new String(closed.getBody(), StandardCharsets.UTF_8));
        assertThat(startedEvent.get("eventType").asText()).isEqualTo("INICIADA");
        assertThat(closedEvent.get("eventType").asText()).isEqualTo("CIERRE");
        assertThat(closedEvent.get("correlationId").asText()).isEqualTo(startedEvent.get("correlationId").asText());
        assertThat(closedEvent.get("httpStatus").asInt()).isEqualTo(401);
    }

    @Test
    void fallaRealDeLaOutboxYBrokerSinTopologiaResponde503() throws Exception {
        rabbitAdmin.deleteExchange(AuditDirectPublisher.EXCHANGE);
        jdbcTemplate.execute("ALTER TABLE audit_outbox RENAME TO audit_outbox_fuera_de_servicio");
        MvcResult result;
        try {
            result = mockMvc.perform(get("/api/v1/admin/audit-logs")).andReturn();
        } finally {
            jdbcTemplate.execute("ALTER TABLE audit_outbox_fuera_de_servicio RENAME TO audit_outbox");
        }

        assertServiceUnavailable(result);
        assertThat(RequestProbe.REACHED.get()).isZero();
        assertThat(rows()).isEmpty();
    }

    @Test
    void siFallaLaOutboxDeInicioSePublicaDirectoYLaSolicitudContinua() throws Exception {
        failOutboxFor(AuditEvents.STARTED);

        mockMvc.perform(get("/api/v1/admin/audit-logs?page=1")).andReturn();

        JsonNode published = receive();
        assertThat(published.get("eventType").asText()).isEqualTo("INICIADA");
        assertThat(published.get("service").asText()).isEqualTo("audit");
        assertThat(published.get("path").asText()).isEqualTo("/api/v1/admin/audit-logs");
        assertThat(RequestProbe.REACHED.get()).as("la solicitud continúa").isEqualTo(1);

        List<Row> rows = rows();
        assertThat(rows).extracting(Row::eventType).containsExactly("CIERRE");
        assertThat(rows.get(0).correlationId()).isEqualTo(published.get("correlationId").asText());
        assertThat(rabbitTemplate.receive(QUEUE, 300)).isNull();
    }

    @Test
    void siFallanOutboxYPublicacionDeInicioResponde503SinAutenticarNiEmitirCierre(CapturedOutput output)
            throws Exception {
        failOutboxFor(AuditEvents.STARTED);
        rabbitAdmin.removeBinding(BINDING);

        MvcResult result = mockMvc.perform(get("/api/v1/admin/audit-logs")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + FAKE_TOKEN)).andReturn();

        assertServiceUnavailable(result);
        assertThat(RequestProbe.REACHED.get()).as("no llega a la seguridad").isZero();
        assertThat(rows()).as("sin INICIADA no se emite CIERRE").isEmpty();
        assertThat(output.getAll()).contains("se responde 503").doesNotContain(FAKE_TOKEN);
    }

    @Test
    void siFallaLaConstruccionDeInicioResponde503SinAutenticar(CapturedOutput output) throws Exception {
        doThrow(new IllegalStateException("serialización fallida (simulado)"))
                .when(auditEvents).started(anyString(), any(), anyString(), anyString());

        assertServiceUnavailable(mockMvc.perform(get("/api/v1/admin/audit-logs")).andReturn());

        assertThat(RequestProbe.REACHED.get()).isZero();
        assertThat(rows()).isEmpty();
        assertThat(rabbitTemplate.receive(QUEUE, 300)).isNull();
        assertThat(output.getAll()).contains("se responde 503").doesNotContain("serialización fallida");
    }

    @Test
    void siFallaLaOutboxDeCierreSePublicaDirecto() throws Exception {
        failOutboxFor(AuditEvents.CLOSED);

        mockMvc.perform(get("/api/v1/admin/audit-logs")).andReturn();

        List<Row> rows = rows();
        assertThat(rows).extracting(Row::eventType).containsExactly("INICIADA");
        JsonNode published = receive();
        assertThat(published.get("eventType").asText()).isEqualTo("CIERRE");
        assertThat(published.get("correlationId").asText()).isEqualTo(rows.get(0).correlationId());
        assertThat(published.get("httpStatus").asInt()).isEqualTo(401);
    }

    @Test
    void siFallanOutboxYPublicacionDeCierreSeConservaLaRespuesta(CapturedOutput output) throws Exception {
        failOutboxFor(AuditEvents.CLOSED);
        rabbitAdmin.removeBinding(BINDING);

        mockMvc.perform(get("/api/v1/admin/audit-logs")).andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());

        assertThat(rows()).extracting(Row::eventType).containsExactly("INICIADA");
        assertThat(output.getAll()).contains("se conserva la respuesta");
    }

    private void failOutboxFor(String eventType) {
        doThrow(new DataAccessResourceFailureException("outbox no disponible (simulado)"))
                .when(outboxWriter).insert(anyString(), eq(eventType), anyString());
    }

    private void assertServiceUnavailable(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.get("code").asText()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(body.get("message").asText()).isEqualTo("Servicio no disponible.");
        assertThat(body.get("correlationId").asText()).matches("^[0-9a-f-]{36}$");
    }

    private JsonNode receive() throws Exception {
        Message message = rabbitTemplate.receive(QUEUE, 5000);
        assertThat(message).as("evento publicado en audit.events").isNotNull();
        return objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
    }

    private List<Row> rows() {
        return AuditOutboxRows.read(jdbcTemplate, objectMapper);
    }
}
