package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.audit.AuditOutboxRows.Row;
import com.ticketera.identidad.auth.User;
import com.ticketera.identidad.auth.UserRepository;
import com.ticketera.identidad.auth.UserRole;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import com.ticketera.identidad.support.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tarea 4.1 en Identidad: cada solicitud HTTP registra INICIADA y CIERRE en la outbox local con el mismo
 * correlationId (el de los cuerpos de error), los campos del contrato y sin datos sensibles.
 */
class HttpAuditTrailTest extends AbstractIntegrationTest {

    private static final String CLIENT_EMAIL = "cliente@example.test";
    private static final String CLIENT_PASSWORD = "clave-del-cliente";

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

    private String adminId;
    private String clientId;
    private String adminToken;
    private String clientToken;

    @BeforeEach
    void setUp() {
        userRepository.deleteAll();
        adminId = createUser("admin@example.test", "ADMINISTRADOR");
        clientId = createUser(CLIENT_EMAIL, "CLIENTE");
        adminToken = TestJwt.valid(adminId, "ADMINISTRADOR");
        clientToken = TestJwt.valid(clientId, "CLIENTE");
        jdbcTemplate.update("DELETE FROM audit_outbox");
    }

    @Test
    void registroExitosoRegistraInicioYCierreConLosCamposDelContrato() throws Exception {
        Instant before = Instant.now();
        mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "Nueva.Persona@Example.TEST", "password", "clave-secreta-1"))))
                .andExpect(status().isCreated());
        Instant after = Instant.now();

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        JsonNode started = rows.get(0).payload();
        assertThat(AuditOutboxRows.fieldNames(started)).containsExactlyElementsOf(AuditOutboxRows.STARTED_FIELDS);
        assertThat(started.get("method").asText()).isEqualTo("POST");
        assertThat(started.get("path").asText()).isEqualTo("/api/v1/auth/register");
        assertThat(OffsetDateTime.parse(started.get("occurredAt").asText()).toInstant())
                .isBetween(before.minusMillis(1), after.plusMillis(1));

        JsonNode closed = rows.get(1).payload();
        assertThat(AuditOutboxRows.fieldNames(closed)).containsExactlyElementsOf(AuditOutboxRows.CLOSED_FIELDS);
        assertThat(closed.get("parentCorrelationId").isNull()).isTrue();
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("NOT_REQUIRED");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(201);
        assertThat(closed.get("durationMs").asLong()).isNotNegative();
        assertThat(OffsetDateTime.parse(closed.get("occurredAt").asText()))
                .isAfterOrEqualTo(OffsetDateTime.parse(started.get("occurredAt").asText()));

        AuditOutboxRows.assertNoneContain(rows, "nueva.persona@example.test", "clave-secreta-1");
    }

    @Test
    void errorDeNegocioUsaElMismoCorrelationIdQueLaRespuesta() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", CLIENT_EMAIL, "password", "otra-clave-1"))))
                .andExpect(status().isConflict())
                .andReturn();

        List<Row> rows = rows();
        String correlationId = AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(responseCorrelationId(result)).isEqualTo(correlationId);
        assertThat(rows.get(1).payload().get("httpStatus").asInt()).isEqualTo(409);
        assertThat(rows.get(1).payload().get("authenticationResult").asText()).isEqualTo("NOT_REQUIRED");
        AuditOutboxRows.assertNoneContain(rows, CLIENT_EMAIL, "otra-clave-1");
    }

    @Test
    void loginExitosoNoRegistraTokenNiCredenciales() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", CLIENT_EMAIL, "password", CLIENT_PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        String accessToken = objectMapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(rows.get(1).payload().get("httpStatus").asInt()).isEqualTo(200);
        assertThat(rows.get(1).payload().get("authenticationResult").asText()).isEqualTo("NOT_REQUIRED");
        assertThat(rows.get(1).payload().has("userId")).isFalse();
        AuditOutboxRows.assertNoneContain(rows, accessToken, CLIENT_PASSWORD, CLIENT_EMAIL);
    }

    @Test
    void loginRechazadoRegistraElCierre401() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", CLIENT_EMAIL, "password", "clave-incorrecta"))))
                .andExpect(status().isUnauthorized())
                .andReturn();

        List<Row> rows = rows();
        assertThat(responseCorrelationId(result)).isEqualTo(AuditOutboxRows.assertStartedAndClosedPair(rows));
        assertThat(rows.get(1).payload().get("httpStatus").asInt()).isEqualTo(401);
        assertThat(rows.get(1).payload().get("authenticationResult").asText()).isEqualTo("NOT_REQUIRED");
        AuditOutboxRows.assertNoneContain(rows, "clave-incorrecta", CLIENT_EMAIL);
    }

    @Test
    void busquedaAutenticadaRegistraUsuarioYRolesSinQueryString() throws Exception {
        mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken)))
                .andExpect(status().isOk());

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(rows.get(0).payload().get("method").asText()).isEqualTo("GET");
        assertThat(rows.get(0).payload().get("path").asText()).isEqualTo("/api/v1/users");
        JsonNode closed = rows.get(1).payload();
        assertThat(AuditOutboxRows.fieldNames(closed))
                .containsExactlyElementsOf(AuditOutboxRows.CLOSED_FIELDS_AUTHENTICATED);
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("AUTHENTICATED");
        assertThat(closed.get("userId").asText()).isEqualTo(adminId);
        assertThat(closed.get("roles")).hasSize(1);
        assertThat(closed.get("roles").get(0).asText()).isEqualTo("ADMINISTRADOR");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(200);
        AuditOutboxRows.assertNoneContain(rows, CLIENT_EMAIL, "cliente%40", "email=", adminToken);
    }

    @Test
    void rutaProtegidaSinTokenRegistraNoAutenticadoYElMismoCorrelationId() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL))
                .andExpect(status().isUnauthorized())
                .andReturn();

        List<Row> rows = rows();
        assertThat(responseCorrelationId(result)).isEqualTo(AuditOutboxRows.assertStartedAndClosedPair(rows));
        JsonNode closed = rows.get(1).payload();
        assertThat(AuditOutboxRows.fieldNames(closed)).containsExactlyElementsOf(AuditOutboxRows.CLOSED_FIELDS);
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("UNAUTHENTICATED");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(401);
        AuditOutboxRows.assertNoneContain(rows, CLIENT_EMAIL);
    }

    @Test
    void tokenInvalidoRegistraNoAutenticadoSinGuardarElToken() throws Exception {
        String forged = TestJwt.signedWithOtherKey(adminId, "ADMINISTRADOR");
        mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(forged)))
                .andExpect(status().isUnauthorized());

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(rows.get(1).payload().get("authenticationResult").asText()).isEqualTo("UNAUTHENTICATED");
        assertThat(rows.get(1).payload().has("userId")).isFalse();
        AuditOutboxRows.assertNoneContain(rows, forged, adminId, CLIENT_EMAIL);
    }

    @Test
    void rolInsuficienteRegistraAutenticadoConElCierre403() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(clientToken)))
                .andExpect(status().isForbidden())
                .andReturn();

        List<Row> rows = rows();
        assertThat(responseCorrelationId(result)).isEqualTo(AuditOutboxRows.assertStartedAndClosedPair(rows));
        JsonNode closed = rows.get(1).payload();
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("AUTHENTICATED");
        assertThat(closed.get("userId").asText()).isEqualTo(clientId);
        assertThat(closed.get("roles").get(0).asText()).isEqualTo("CLIENTE");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(403);
        AuditOutboxRows.assertNoneContain(rows, clientToken, CLIENT_EMAIL);
    }

    @Test
    void solicitudInvalidaDeUnAdministradorRegistraElCierre400() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/users?email={email}", "no-es-un-correo")
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken)))
                .andExpect(status().isBadRequest())
                .andReturn();

        List<Row> rows = rows();
        assertThat(responseCorrelationId(result)).isEqualTo(AuditOutboxRows.assertStartedAndClosedPair(rows));
        assertThat(rows.get(1).payload().get("authenticationResult").asText()).isEqualTo("AUTHENTICATED");
        assertThat(rows.get(1).payload().get("httpStatus").asInt()).isEqualTo(400);
        AuditOutboxRows.assertNoneContain(rows, "no-es-un-correo");
    }

    @Test
    void asignacionDeRolRegistraLaRutaYElCierre200() throws Exception {
        mockMvc.perform(put("/api/v1/users/{userId}/roles/EVENT_OWNER", clientId)
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken)))
                .andExpect(status().isOk());

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(rows.get(0).payload().get("method").asText()).isEqualTo("PUT");
        assertThat(rows.get(0).payload().get("path").asText()).isEqualTo("/api/v1/users/" + clientId + "/roles/EVENT_OWNER");
        assertThat(rows.get(1).payload().get("authenticationResult").asText()).isEqualTo("AUTHENTICATED");
        assertThat(rows.get(1).payload().get("httpStatus").asInt()).isEqualTo(200);
    }

    @Test
    void rutaInexistenteRegistraNoAutenticadoAunqueLleveUnBearerValido() throws Exception {
        mockMvc.perform(get("/api/v1/no-existe").header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken)))
                .andExpect(status().isForbidden());

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        JsonNode closed = rows.get(1).payload();
        assertThat(AuditOutboxRows.fieldNames(closed)).containsExactlyElementsOf(AuditOutboxRows.CLOSED_FIELDS);
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("UNAUTHENTICATED");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(403);
        AuditOutboxRows.assertNoneContain(rows, adminToken);
    }

    @Test
    void parametrosDeRutaNoSeRegistranEnPath() throws Exception {
        // contratos-v2.md:377 (ruta sin query string) y :508 (sin tokens): los parámetros de ruta (;…) no forman
        // parte de la ruta y pueden llevar identificadores de sesión.
        MvcResult result = mockMvc.perform(get("/api/v1/users;jsessionid=SESION-SECRETA-123?email={email}", CLIENT_EMAIL)
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken)))
                .andReturn();

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(rows.get(0).payload().get("path").asText()).isEqualTo("/api/v1/users");
        assertThat(rows.get(1).payload().get("httpStatus").asInt()).isEqualTo(result.getResponse().getStatus());
        AuditOutboxRows.assertNoneContain(rows, "SESION-SECRETA-123", "jsessionid", ";", CLIENT_EMAIL, adminToken);
    }

    @Test
    void cabeceraDePadreSeIgnoraEnRutaPublica() throws Exception {
        // contratos-v2.md:417: en rutas públicas se ignora X-Parent-Correlation-Id; el receptor genera su propio
        // correlationId y, sin padre validado, parentCorrelationId es null.
        String parent = "3f0c9a1e-0000-4000-8000-000000000001";
        mockMvc.perform(post("/api/v1/auth/register").header("X-Parent-Correlation-Id", parent)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "padre@example.test", "password", "clave-secreta-1"))))
                .andExpect(status().isCreated());

        List<Row> rows = rows();
        String correlationId = AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(correlationId).isNotEqualTo(parent);
        assertThat(rows.get(1).payload().get("parentCorrelationId").isNull()).isTrue();
        AuditOutboxRows.assertNoneContain(rows, parent);
    }

    @Test
    void cadaSolicitudTieneSuPropioCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken))).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/users?email={email}", CLIENT_EMAIL)
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken))).andExpect(status().isOk());

        List<Row> rows = rows();
        assertThat(rows).hasSize(4);
        assertThat(rows.stream().map(Row::correlationId).distinct()).hasSize(2);
        for (String correlationId : rows.stream().map(Row::correlationId).distinct().toList()) {
            assertThat(rows.stream().filter(row -> row.correlationId().equals(correlationId)).map(Row::eventType))
                    .containsExactlyInAnyOrder("INICIADA", "CIERRE");
        }
    }

    private List<Row> rows() {
        return AuditOutboxRows.read(jdbcTemplate, objectMapper);
    }

    private String responseCorrelationId(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("correlationId").asText();
    }

    private String json(Map<String, String> body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    private String createUser(String email, String role) {
        User user = new User(email, passwordEncoder.encode(CLIENT_PASSWORD));
        user.addRole(new UserRole(user, role));
        userRepository.saveAndFlush(user);
        return user.getId().toString();
    }
}
