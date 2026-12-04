package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ticketera.identidad.auth.UserAdminService;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import com.ticketera.identidad.support.TestJwt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionBlockedEvent;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.RabbitMQContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * B1, etapa 2a, con PostgreSQL y RabbitMQ reales: si falló la outbox y la conexión de publicación vigente está
 * bloqueada por el broker (alarma de memoria real), el respaldo directo se omite sin iniciar el envío. INICIADA
 * responde 503 sin ejecutar la lógica de negocio; un CIERRE omitido no cambia la respuesta. Al desbloquearse, el
 * respaldo vuelve a publicar; una conexión nueva empieza sin bloqueo conocido y el aviso tardío de la anterior no la
 * afecta.
 *
 * <p>El bloqueo se provoca con {@code rabbitmqctl set_vm_memory_high_watermark 0} en un broker propio de la clase.
 * En estas pruebas, el aviso de bloqueo no llega mientras la conexión no publica (se comprueba durante 3 s) y llega
 * después de un primer intento de publicación, que se hace con una sonda fuera de {@code audit.events}.
 */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class AuditBrokerBlockedFallbackTest extends AbstractIntegrationTest {

    private static final String QUEUE = AuditTestTopology.EVENTS_QUEUE;
    private static final Duration NOTICE = Duration.ofSeconds(15);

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
    private UserAdminService userAdminService;

    @Autowired
    private AuditPublishConnectionState state;

    @Autowired
    private CachingConnectionFactory connectionFactory;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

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
        rabbitAdmin.initialize();
        rabbitAdmin.purgeQueue(QUEUE, false);
        jdbcTemplate.update("DELETE FROM audit_outbox");
    }

    @AfterEach
    void tearDown() throws Exception {
        reset(outboxWriter, directPublisher, userAdminService);
        unblockBroker();
    }

    @Test
    void laConexionSeguidaEsLaQueUsaElTemplateParaPublicar() {
        com.rabbitmq.client.Connection publishing = rabbitTemplate.execute(channel -> channel.getConnection());
        assertThat(state.currentConnection()).isNotNull().isSameAs(publishing);
        assertThat(state.isCurrentConnectionBlocked()).isFalse();
    }

    @Test
    @Timeout(90)
    void conElBloqueoConocidoInicioResponde503YCierreConservaLaRespuestaSinIniciarElEnvio(CapturedOutput output)
            throws Exception {
        MvcResult reference = mockMvc.perform(search()).andReturn();
        jdbcTemplate.update("DELETE FROM audit_outbox");
        clearInvocations(userAdminService, directPublisher);

        blockBrokerAndAwaitNotice();

        doThrow(new DataAccessResourceFailureException("outbox no disponible (simulado)"))
                .when(outboxWriter).insert(anyString(), eq(AuditEvents.STARTED), anyString());
        long start = System.nanoTime();
        MvcResult started = mockMvc.perform(search()).andReturn();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(started.getResponse().getStatus()).isEqualTo(503);
        assertThat(elapsedMs).as("sin esperar la confirmación").isLessThan(2_000);
        verify(userAdminService, never()).searchClient(anyString());
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());
        assertThat(output.getAll()).containsPattern(omitted(AuditEvents.STARTED));

        reset(outboxWriter);
        doThrow(new DataAccessResourceFailureException("outbox no disponible (simulado)"))
                .when(outboxWriter).insert(anyString(), eq(AuditEvents.CLOSED), anyString());
        MvcResult closed = mockMvc.perform(search()).andReturn();

        assertThat(closed.getResponse().getStatus()).as("respuesta sin cambios")
                .isEqualTo(reference.getResponse().getStatus());
        assertThat(bodyWithoutCorrelationId(closed)).isEqualTo(bodyWithoutCorrelationId(reference));
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());
        assertThat(output.getAll()).containsPattern(omitted(AuditEvents.CLOSED))
                .doesNotContain("se intenta la publicación directa");

        unblockBroker();
        assertThat(rabbitTemplate.receive(QUEUE, 1_000)).as("no se envió nada").isNull();
    }

    @Test
    @Timeout(90)
    void alDesbloquearseElRespaldoVuelveAPublicar() throws Exception {
        MvcResult reference = mockMvc.perform(search()).andReturn();
        blockBrokerAndAwaitNotice();
        unblockBroker();
        await().atMost(NOTICE).until(() -> !state.isCurrentConnectionBlocked());

        doThrow(new DataAccessResourceFailureException("outbox no disponible (simulado)"))
                .when(outboxWriter).insert(anyString(), eq(AuditEvents.STARTED), anyString());
        MvcResult result = mockMvc.perform(search()).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(reference.getResponse().getStatus());
        verify(directPublisher, times(1)).publish(anyString(), eq(AuditEvents.STARTED), anyString());
        assertThat(receiveEventType()).isEqualTo(AuditEvents.STARTED);
    }

    @Test
    @Timeout(90)
    void unaConexionNuevaEmpiezaSinBloqueoYElAvisoTardioDeLaAnteriorNoLaAfecta() throws Exception {
        MvcResult reference = mockMvc.perform(search()).andReturn();
        blockBrokerAndAwaitNotice();
        com.rabbitmq.client.Connection previous = state.currentConnection();

        connectionFactory.resetConnection();
        assertThat(state.isCurrentConnectionBlocked()).as("al cerrarse, la conexión deja de contar").isFalse();
        unblockBroker();
        rabbitAdmin.initialize();
        com.rabbitmq.client.Connection renewed = state.currentConnection();
        assertThat(renewed).isNotNull().isNotSameAs(previous);
        assertThat(state.isCurrentConnectionBlocked()).isFalse();

        // Aviso tardío de la conexión anterior, ya cerrada.
        Connection late = mock(Connection.class);
        when(late.getDelegate()).thenReturn(previous);
        eventPublisher.publishEvent(new ConnectionBlockedEvent(late, "aviso tardío"));
        assertThat(state.isCurrentConnectionBlocked()).as("no afecta a la conexión vigente").isFalse();

        doThrow(new DataAccessResourceFailureException("outbox no disponible (simulado)"))
                .when(outboxWriter).insert(anyString(), eq(AuditEvents.STARTED), anyString());
        MvcResult result = mockMvc.perform(search()).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(reference.getResponse().getStatus());
        verify(directPublisher, times(1)).publish(anyString(), eq(AuditEvents.STARTED), anyString());
        assertThat(receiveEventType()).isEqualTo(AuditEvents.STARTED);
    }

    private MockHttpServletRequestBuilder search() {
        return get("/api/v1/users").param("email", "nadie@example.test").header(HttpHeaders.AUTHORIZATION,
                TestJwt.bearer(TestJwt.valid(UUID.randomUUID().toString(), "ADMINISTRADOR")));
    }

    /**
     * Activa la alarma de memoria, comprueba que sin publicar no llega aviso y hace un primer intento fuera de
     * {@code audit.events} (cola inexistente del exchange por defecto). Espera el aviso de bloqueo de la conexión
     * vigente.
     */
    private void blockBrokerAndAwaitNotice() throws Exception {
        assertThat(state.currentConnection()).as("conexión de publicación abierta").isNotNull();
        rabbitmqctl("set_vm_memory_high_watermark", "0");
        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(4))
                .until(() -> !state.isCurrentConnectionBlocked());
        rabbitTemplate.convertAndSend("", "sonda-de-bloqueo-inexistente", "sonda");
        await().atMost(NOTICE).until(state::isCurrentConnectionBlocked);
    }

    /** Línea de log de un respaldo omitido; no anuncia un intento de publicación. */
    private static String omitted(String eventType) {
        return "falló la persistencia local de " + eventType + " \\(correlationId=[^,]+, "
                + "causa=DataAccessResourceFailureException\\) y la conexión de publicación está bloqueada por el "
                + "broker; se omite la publicación directa\\.";
    }

    private void unblockBroker() throws Exception {
        rabbitmqctl("set_vm_memory_high_watermark", "0.4");
    }

    private static void rabbitmqctl(String... arguments) throws Exception {
        String[] command = new String[arguments.length + 1];
        command[0] = "rabbitmqctl";
        System.arraycopy(arguments, 0, command, 1, arguments.length);
        ExecResult result = RABBIT.execInContainer(command);
        assertThat(result.getExitCode()).as(String.join(" ", command)).isZero();
    }

    private String receiveEventType() throws Exception {
        Message message = rabbitTemplate.receive(QUEUE, 5_000);
        assertThat(message).as("evento publicado por el respaldo").isNotNull();
        return objectMapper.readTree(message.getBody()).get("eventType").asText();
    }

    private JsonNode bodyWithoutCorrelationId(MvcResult result) throws Exception {
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        if (body instanceof ObjectNode object) {
            object.remove("correlationId");
        }
        return body;
    }
}
