package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.audit.AuditOutboxRows.Row;
import com.ticketera.identidad.auth.User;
import com.ticketera.identidad.auth.UserAdminService;
import com.ticketera.identidad.auth.UserRepository;
import com.ticketera.identidad.auth.UserRole;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import com.ticketera.identidad.support.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.RabbitMQContainer;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tarea 4.1 en Identidad: respaldo de la outbox con publicación directa a RabbitMQ (confirmación del broker
 * y verificación de ruta), 503 sin autenticar si INICIADA no puede registrarse, conservación de la respuesta
 * si falla el CIERRE, CIERRE ante excepciones y orden respecto de la lógica de negocio.
 *
 * <p>Los fallos de persistencia se inyectan en {@link AuditOutboxWriter}; el fallo de publicación se
 * provoca dejando el exchange sin binding, de modo que el broker devuelve el mensaje por falta de ruta.
 */
@ExtendWith(OutputCaptureExtension.class)
class HttpAuditFallbackTest extends AbstractIntegrationTest {

    private static final String CLIENT_EMAIL = "cliente@example.test";
    private static final String PASSWORD = "clave-del-cliente";
    private static final String NEW_EMAIL = "nueva.persona@example.test";
    private static final String NEW_PASSWORD = "clave-secreta-1";
    private static final String QUEUE = "audit.events";

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    @MockitoSpyBean
    private AuditOutboxWriter outboxWriter;

    @MockitoSpyBean
    private UserAdminService userAdminService;

    @MockitoSpyBean
    private AuditEvents auditEvents;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private ConnectionFactory connectionFactory;

    private RabbitAdmin rabbitAdmin;
    private Binding binding;
    private String adminId;
    private String adminToken;

    @BeforeEach
    void setUp() {
        userRepository.deleteAll();
        adminId = createUser("admin@example.test", "ADMINISTRADOR");
        createUser(CLIENT_EMAIL, "CLIENTE");
        adminToken = TestJwt.valid(adminId, "ADMINISTRADOR");

        // Ruta de auditoría (contratos-v2.md, sección 3), redeclarada con los mismos argumentos que
        // AuditTopologyConfig para restaurarla después de los casos que la eliminan.
        rabbitAdmin = new RabbitAdmin(connectionFactory);
        DirectExchange exchange = new DirectExchange(AuditDirectPublisher.EXCHANGE, true, false);
        Queue queue = new Queue(QUEUE, true);
        binding = BindingBuilder.bind(queue).to(exchange).with(AuditDirectPublisher.ROUTING_KEY);
        rabbitAdmin.declareExchange(exchange);
        rabbitAdmin.declareQueue(queue);
        rabbitAdmin.declareBinding(binding);
        rabbitAdmin.purgeQueue(QUEUE, false);

        jdbcTemplate.update("DELETE FROM audit_outbox");
    }

    @Test
    void siFallaLaOutboxDeInicioSePublicaDirectoYLaSolicitudContinua() throws Exception {
        failOutboxFor("INICIADA");

        register().andExpect(status().isCreated());

        JsonNode started = receiveEvent();
        assertThat(started.get("eventType").asText()).isEqualTo("INICIADA");
        assertThat(started.get("path").asText()).isEqualTo("/api/v1/auth/register");
        List<Row> rows = rows();
        assertThat(rows).extracting(Row::eventType).containsExactly("CIERRE");
        assertThat(rows.get(0).correlationId()).isEqualTo(started.get("correlationId").asText());
        assertThat(rows.get(0).payload().get("httpStatus").asInt()).isEqualTo(201);
        assertThat(userRepository.findByEmail(NEW_EMAIL)).isPresent();
        assertThat(started.toString()).doesNotContain(NEW_PASSWORD, NEW_EMAIL);
    }

    @Test
    void sinOutboxNiPublicacionDeInicioResponde503SinAutenticarNiEjecutarLaSolicitud(CapturedOutput output)
            throws Exception {
        failOutboxFor("INICIADA");
        rabbitAdmin.removeBinding(binding);

        // Un token inválido daría 401 si se autenticara: el 503 muestra que no se llegó a autenticar.
        String forged = TestJwt.signedWithOtherKey(adminId, "ADMINISTRADOR");
        assertServiceUnavailable(mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(forged))).andReturn());
        // Con un token válido tampoco se ejecuta la lógica de negocio.
        assertServiceUnavailable(mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken))).andReturn());
        assertServiceUnavailable(register().andReturn());

        verify(userAdminService, never()).searchClient(anyString());
        assertThat(userRepository.findByEmail(NEW_EMAIL)).isEmpty();
        assertThat(rows()).as("sin INICIADA no se emite CIERRE").isEmpty();
        assertThat(rabbitTemplate.receive(QUEUE, 500)).isNull();
        assertThat(output.getAll()).contains("se responde 503")
                .doesNotContain(NEW_PASSWORD, NEW_EMAIL, CLIENT_EMAIL, adminToken, forged);
    }

    @Test
    void siFallaLaConstruccionDeInicioResponde503SinAutenticarNiEjecutarLaSolicitud(CapturedOutput output)
            throws Exception {
        // Si INICIADA no puede construirse, tampoco puede registrarse: mismo resultado que contratos-v2.md:419.
        doThrow(new IllegalStateException("serialización fallida (simulado)"))
                .when(auditEvents).started(anyString(), any(), anyString(), anyString());

        String forged = TestJwt.signedWithOtherKey(adminId, "ADMINISTRADOR");
        assertServiceUnavailable(mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(forged))).andReturn());
        assertServiceUnavailable(register().andReturn());

        verify(userAdminService, never()).searchClient(anyString());
        verify(outboxWriter, never()).insert(anyString(), anyString(), anyString());
        assertThat(userRepository.findByEmail(NEW_EMAIL)).isEmpty();
        assertThat(rows()).as("sin INICIADA no se emite CIERRE").isEmpty();
        assertThat(rabbitTemplate.receive(QUEUE, 500)).isNull();
        assertThat(output.getAll()).contains("se responde 503")
                .doesNotContain(NEW_PASSWORD, NEW_EMAIL, CLIENT_EMAIL, forged, "serialización fallida");
    }

    @Test
    void siFallaLaOutboxDeCierreSePublicaDirecto() throws Exception {
        failOutboxFor("CIERRE");

        register().andExpect(status().isCreated());

        JsonNode closed = receiveEvent();
        assertThat(closed.get("eventType").asText()).isEqualTo("CIERRE");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(201);
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("NOT_REQUIRED");
        List<Row> rows = rows();
        assertThat(rows).extracting(Row::eventType).containsExactly("INICIADA");
        assertThat(rows.get(0).correlationId()).isEqualTo(closed.get("correlationId").asText());
    }

    @Test
    void sinOutboxNiPublicacionDeCierreSeConservaLaRespuestaOriginal(CapturedOutput output) throws Exception {
        failOutboxFor("CIERRE");
        rabbitAdmin.removeBinding(binding);

        MvcResult result = register().andExpect(status().isCreated()).andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.get("email").asText()).isEqualTo(NEW_EMAIL);
        assertThat(body.get("roles").get(0).asText()).isEqualTo("CLIENTE");
        assertThat(userRepository.findByEmail(NEW_EMAIL)).isPresent();
        assertThat(rows()).extracting(Row::eventType).containsExactly("INICIADA");
        assertThat(output.getAll()).contains("no se pudo registrar CIERRE")
                .doesNotContain(NEW_PASSWORD).doesNotContainIgnoringCase(NEW_EMAIL);
    }

    @Test
    void excepcionNoControladaRegistraCierre500() throws Exception {
        doThrow(new IllegalStateException("fallo simulado")).when(userAdminService).searchClient(anyString());

        assertThatThrownBy(() -> mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken))))
                .hasRootCauseInstanceOf(IllegalStateException.class);

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        JsonNode closed = rows.get(1).payload();
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(500);
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("AUTHENTICATED");
        assertThat(closed.get("userId").asText()).isEqualTo(adminId);
        AuditOutboxRows.assertNoneContain(rows, CLIENT_EMAIL, adminToken, "fallo simulado");
    }

    @Test
    void inicioSeRegistraAntesDeLaLogicaYCierreDespues() throws Exception {
        mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken)))
                .andExpect(status().isOk());

        InOrder order = inOrder(outboxWriter, userAdminService);
        order.verify(outboxWriter).insert(anyString(), eq("INICIADA"), anyString());
        order.verify(userAdminService).searchClient(anyString());
        order.verify(outboxWriter).insert(anyString(), eq("CIERRE"), anyString());
    }

    @Test
    void brokerSinTopologiaDeAuditoriaResponde503SinEsperarElTimeoutDeConfirmacion() throws Exception {
        // RabbitMQ recién levantado: nadie declaró ticketera.audit. La publicación directa no puede entregarse.
        failOutboxFor("INICIADA");
        rabbitAdmin.deleteExchange(AuditDirectPublisher.EXCHANGE);

        String forged = TestJwt.signedWithOtherKey(adminId, "ADMINISTRADOR");
        long start = System.nanoTime();
        MvcResult result = mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(forged))).andReturn();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertServiceUnavailable(result);
        assertThat(elapsedMs).as("el cierre del canal resuelve la confirmación antes del timeout de 5 s")
                .isLessThan(5_000);
        verify(userAdminService, never()).searchClient(anyString());
        assertThat(rows()).as("sin INICIADA no se emite CIERRE").isEmpty();
    }

    @Test
    void brokerSinTopologiaDeAuditoriaConservaLaRespuestaSiFallaElCierre(CapturedOutput output) throws Exception {
        failOutboxFor("CIERRE");
        rabbitAdmin.deleteExchange(AuditDirectPublisher.EXCHANGE);

        register().andExpect(status().isCreated());

        assertThat(userRepository.findByEmail(NEW_EMAIL)).isPresent();
        assertThat(rows()).extracting(Row::eventType).containsExactly("INICIADA");
        assertThat(output.getAll()).contains("no se pudo registrar CIERRE");
    }

    @Test
    void fallaRealDeLaOutboxPublicaDirectoUnMensajePersistenteQueEsperaSinConsumidor() throws Exception {
        // Sin espías: la tabla no existe y JdbcTemplate lanza la excepción real de Spring.
        jdbcTemplate.execute("ALTER TABLE audit_outbox RENAME TO audit_outbox_fuera_de_servicio");
        try {
            register().andExpect(status().isCreated());
        } finally {
            jdbcTemplate.execute("ALTER TABLE audit_outbox_fuera_de_servicio RENAME TO audit_outbox");
        }

        assertThat(userRepository.findByEmail(NEW_EMAIL)).isPresent();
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
        assertThat(closedEvent.get("httpStatus").asInt()).isEqualTo(201);
    }

    @Test
    void fallaRealDeLaOutboxYBrokerSinTopologiaResponde503() throws Exception {
        rabbitAdmin.deleteExchange(AuditDirectPublisher.EXCHANGE);
        jdbcTemplate.execute("ALTER TABLE audit_outbox RENAME TO audit_outbox_fuera_de_servicio");
        try {
            assertServiceUnavailable(register().andReturn());
        } finally {
            jdbcTemplate.execute("ALTER TABLE audit_outbox_fuera_de_servicio RENAME TO audit_outbox");
        }

        assertThat(userRepository.findByEmail(NEW_EMAIL)).isEmpty();
        assertThat(rows()).isEmpty();
    }

    private void failOutboxFor(String eventType) {
        doThrow(new DataAccessResourceFailureException("outbox no disponible (simulado)"))
                .when(outboxWriter).insert(anyString(), eq(eventType), anyString());
    }

    private org.springframework.test.web.servlet.ResultActions register() throws Exception {
        return mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", NEW_EMAIL, "password", NEW_PASSWORD))));
    }

    private void assertServiceUnavailable(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.get("code").asText()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(body.get("message").asText()).isEqualTo("Servicio no disponible.");
        assertThat(body.get("correlationId").asText())
                .matches("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    }

    private JsonNode receiveEvent() throws Exception {
        Message message = rabbitTemplate.receive(QUEUE, 5000);
        assertThat(message).as("evento publicado directamente en " + QUEUE).isNotNull();
        assertThat(rabbitTemplate.receive(QUEUE, 200)).as("un solo evento publicado").isNull();
        return objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
    }

    private List<Row> rows() {
        return AuditOutboxRows.read(jdbcTemplate, objectMapper);
    }

    private String createUser(String email, String role) {
        User user = new User(email, passwordEncoder.encode(PASSWORD));
        user.addRole(new UserRole(user, role));
        userRepository.saveAndFlush(user);
        return user.getId().toString();
    }
}
