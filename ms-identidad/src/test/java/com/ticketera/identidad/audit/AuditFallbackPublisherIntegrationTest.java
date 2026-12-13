package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Reason;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Result;
import com.ticketera.identidad.auth.UserAdminService;
import com.ticketera.identidad.common.CorrelationIdFilter;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import com.ticketera.identidad.support.TestJwt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessResourceFailureException;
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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * B1, etapa 2b, paso 3, con PostgreSQL y RabbitMQ reales: el respaldo con plazo conectado a {@link AuditRecorder}.
 * El plazo y los cupos se configuran solo en este contexto de prueba; la outbox falla de forma simulada (no por un
 * timeout real de PostgreSQL) y solo para los tipos de evento de cada caso.
 *
 * <ul>
 *   <li>Con la cola enlazada, INICIADA y CIERRE se confirman: la operación se ejecuta, la respuesta no cambia y la
 *       cola recibe una sola copia de cada evento con el correlationId de la solicitud.</li>
 *   <li>Sin un enlace aplicable en el exchange existente, el broker confirma y devuelve el mensaje (NO_ROUTE): el
 *       resultado es {@code SIN_RUTA}, no {@code CONFIRMADA}. INICIADA responde 503 sin ejecutar la operación; en
 *       un caso aparte, con INICIADA registrada en la outbox, CIERRE conserva la respuesta.</li>
 * </ul>
 *
 * <p>En ningún caso se usa {@link AuditDirectPublisher}. La confirmación tardía no se cubre aquí: Spring completa el
 * futuro de la confirmación en el hilo de la conexión, antes de los callbacks, y no hay un punto de espera del lado
 * cliente sin cambiar el código de producción; queda cubierta por {@code AuditFallbackPublisherTest}. Estas pruebas
 * no demuestran un presupuesto HTTP de extremo a extremo.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {"audit.direct-publish.fallback-timeout=5s",
        "audit.direct-publish.fallback-max-concurrent=2", "audit.direct-publish.fallback-max-pending=2"})
@DirtiesContext
class AuditFallbackPublisherIntegrationTest extends AbstractIntegrationTest {

    private static final String QUEUE = AuditTestTopology.EVENTS_QUEUE;
    private static final int MAX_PENDING = 2;

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    @MockitoSpyBean
    private AuditOutboxWriter outboxWriter;

    @MockitoSpyBean
    private AuditDirectPublisher directPublisher;

    @MockitoSpyBean
    private AuditFallbackPublisher fallbackPublisher;

    @MockitoSpyBean
    private UserAdminService userAdminService;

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

    private final List<Result> results = new CopyOnWriteArrayList<>();
    private MvcResult reference;

    @BeforeEach
    void setUp() throws Exception {
        rabbitAdmin.initialize();
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        rabbitAdmin.purgeQueue(QUEUE, false);
        assertThat(fallbackPublisher.isEnabled()).as("respaldo con plazo activo solo en esta prueba").isTrue();
        doAnswer(invocation -> {
            Result result = (Result) invocation.callRealMethod();
            results.add(result);
            return result;
        }).when(fallbackPublisher).publish(anyString(), anyString(), anyString());

        // Respuesta de referencia con la outbox disponible; la outbox se vacía y el relay está apagado.
        reference = mockMvc.perform(search()).andReturn();
        jdbcTemplate.update("DELETE FROM audit_outbox");
        clearInvocations(outboxWriter, directPublisher, fallbackPublisher, userAdminService);
        results.clear();
    }

    @AfterEach
    void tearDown() {
        reset(outboxWriter, directPublisher, fallbackPublisher, userAdminService);
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        rabbitAdmin.purgeQueue(QUEUE, false);
        jdbcTemplate.update("DELETE FROM audit_outbox");
    }

    @Test
    @Timeout(60)
    void conLaColaEnlazadaSeConfirmanAmbosEventosYLaColaRecibeUnaSolaCopiaDeCadaUno() throws Exception {
        failOutboxFor(AuditEvents.STARTED, AuditEvents.CLOSED);

        MvcResult result = mockMvc.perform(search()).andReturn();

        assertSameResponse(result);
        verify(userAdminService, times(1)).searchClient(anyString());
        assertThat(results).extracting(Result::reason).containsExactly(Reason.ACK, Reason.ACK);
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());

        String correlationId = correlationId(result);
        JsonNode first = receive();
        JsonNode second = receive();
        assertThat(List.of(first.get("eventType").asText(), second.get("eventType").asText()))
                .containsExactly(AuditEvents.STARTED, AuditEvents.CLOSED);
        assertThat(first.get("correlationId").asText()).isEqualTo(correlationId);
        assertThat(second.get("correlationId").asText()).isEqualTo(correlationId);
        assertThat(rabbitTemplate.receive(QUEUE, 1_000)).as("una sola copia de cada evento").isNull();
        assertThat(outboxRows()).as("nada quedó en la outbox para reenviar").isZero();
        assertThat(fallbackPublisher.availablePermits()).isEqualTo(MAX_PENDING);
    }

    @Test
    @Timeout(60)
    void sinRutaIniciadaSeClasificaSinRutaYResponde503SinEjecutarLaOperacion(CapturedOutput output) {
        rabbitAdmin.removeBinding(AuditTestTopology.eventsBinding());
        failOutboxFor(AuditEvents.STARTED);

        MvcResult result = perform();

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        verify(userAdminService, never()).searchClient(anyString());
        assertThat(results).extracting(Result::reason).as("ack con devolución no cuenta como confirmada")
                .containsExactly(Reason.SIN_RUTA);
        verify(fallbackPublisher, times(1)).publish(anyString(), anyString(), anyString());
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());
        assertThat(output.getAll()).contains("motivo=SIN_RUTA, respuesta=NO_ROUTE")
                .doesNotContain("falló también la publicación directa");
        assertThat(fallbackPublisher.availablePermits()).as("el ack liberó el cupo").isEqualTo(MAX_PENDING);

        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        assertThat(rabbitTemplate.receive(QUEUE, 1_000)).as("no se enrutó ni se reenvió").isNull();
    }

    @Test
    @Timeout(60)
    void sinRutaCierreConIniciadaRegistradaConservaLaRespuesta(CapturedOutput output) throws Exception {
        rabbitAdmin.removeBinding(AuditTestTopology.eventsBinding());
        failOutboxFor(AuditEvents.CLOSED);

        MvcResult result = mockMvc.perform(search()).andReturn();

        assertSameResponse(result);
        verify(userAdminService, times(1)).searchClient(anyString());
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM audit_outbox WHERE correlation_id = ? "
                + "AND event_type = ?", Integer.class, correlationId(result), AuditEvents.STARTED))
                .as("INICIADA quedó registrada en la outbox").isEqualTo(1);
        assertThat(results).extracting(Result::reason).containsExactly(Reason.SIN_RUTA);
        verify(fallbackPublisher, times(1)).publish(anyString(), eq(AuditEvents.CLOSED), anyString());
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());
        assertThat(output.getAll()).contains("motivo=SIN_RUTA, respuesta=NO_ROUTE")
                .doesNotContain("falló también la publicación directa");

        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        assertThat(rabbitTemplate.receive(QUEUE, 1_000)).as("CIERRE no se enrutó ni se reenvió").isNull();
    }

    private MockHttpServletRequestBuilder search() {
        return get("/api/v1/users").param("email", "nadie@example.test").header(HttpHeaders.AUTHORIZATION,
                TestJwt.bearer(TestJwt.valid(UUID.randomUUID().toString(), "ADMINISTRADOR")));
    }

    private MvcResult perform() {
        try {
            return mockMvc.perform(search()).andReturn();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void failOutboxFor(String... eventTypes) {
        for (String eventType : eventTypes) {
            doThrow(new DataAccessResourceFailureException("outbox no disponible (simulado)"))
                    .when(outboxWriter).insert(anyString(), eq(eventType), anyString());
        }
    }

    private void assertSameResponse(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).as("respuesta sin cambios")
                .isEqualTo(reference.getResponse().getStatus());
        assertThat(bodyWithoutCorrelationId(result)).isEqualTo(bodyWithoutCorrelationId(reference));
    }

    private static String correlationId(MvcResult result) {
        return (String) result.getRequest().getAttribute(CorrelationIdFilter.ATTRIBUTE);
    }

    private JsonNode receive() throws Exception {
        Message message = rabbitTemplate.receive(QUEUE, 5_000);
        assertThat(message).as("evento publicado por el respaldo con plazo").isNotNull();
        return objectMapper.readTree(message.getBody());
    }

    private int outboxRows() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM audit_outbox", Integer.class);
    }

    private JsonNode bodyWithoutCorrelationId(MvcResult result) throws Exception {
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        if (body instanceof ObjectNode object) {
            object.remove("correlationId");
        }
        return body;
    }
}
