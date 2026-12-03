package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.bitacora.audit.AuditOutboxRows.Row;
import com.ticketera.bitacora.support.AbstractIntegrationTest;
import com.ticketera.bitacora.support.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Tarea 4.3, parte B: {@code GET /api/v1/admin/audit-logs} (contratos-v2.md, "Consulta administrativa"). JWT RS256
 * con rol {@code ADMINISTRADOR}; filtros, paginación, orden descendente, metadatos, forma de cada evento y errores
 * contractuales. Los eventos se insertan directamente en {@code audit_logs} (el consumidor central está apagado),
 * así que las solicitudes de la propia consulta no alteran los resultados.
 */
class AuditLogQueryControllerTest extends AbstractIntegrationTest {

    private static final String PATH = "/api/v1/admin/audit-logs";
    private static final String ADMIN_ID = "admin-001";
    private static final String ADMIN = TestJwt.bearer(TestJwt.valid(ADMIN_ID, "ADMINISTRADOR"));

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM audit_logs");
        jdbcTemplate.update("DELETE FROM audit_outbox");
        // A: identity, inicio y cierre autenticado. B: events, cierre con padre. C: sales, solo cierre.
        started("00000000-0000-4000-8000-000000000001", "A", "identity", "2026-12-01T10:00:00-03:00", "GET",
                "/api/v1/users");
        closed("00000000-0000-4000-8000-000000000002", "A", "identity", "2026-12-01T10:00:01-03:00", null, "u1",
                "[\"ADMINISTRADOR\"]", "AUTHENTICATED", 200, 5);
        started("00000000-0000-4000-8000-000000000003", "B", "events", "2026-12-10T09:00:00-03:00", "POST",
                "/api/v1/events");
        closed("00000000-0000-4000-8000-000000000004", "B", "events", "2026-12-10T09:00:02-03:00", "p-1", "u2",
                "[\"EVENT_OWNER\"]", "AUTHENTICATED", 201, 2000);
        closed("00000000-0000-4000-8000-000000000005", "C", "sales", "2026-12-20T12:00:00-03:00", null, null, null,
                "UNAUTHENTICATED", 401, 1);
    }

    // ---------------------------------------------------------------- autenticación y autorización

    @Test
    void sinTokenResponde401ContractualYElCierreQuedaSinAutenticar() throws Exception {
        MvcResult result = mockMvc.perform(get(PATH).param("page", "1").param("size", "20")).andReturn();

        assertError(result, 401, "UNAUTHORIZED", "Credenciales inválidas o ausentes.");
        JsonNode closed = closedOfThisRequest();
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("UNAUTHENTICATED");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(401);
        assertThat(closed.has("userId")).isFalse();
    }

    static Stream<String> invalidAuthorizations() {
        return Stream.of(
                TestJwt.bearer(TestJwt.signedWithOtherKey(ADMIN_ID, "ADMINISTRADOR")),
                TestJwt.bearer(TestJwt.expired(ADMIN_ID, "ADMINISTRADOR")),
                TestJwt.bearer(TestJwt.hs256(ADMIN_ID, "ADMINISTRADOR")),
                TestJwt.bearer(TestJwt.unsigned(ADMIN_ID, "ADMINISTRADOR")),
                TestJwt.bearer(TestJwt.withoutSubject("ADMINISTRADOR")),
                TestJwt.bearer(TestJwt.withoutExpiration(ADMIN_ID, "ADMINISTRADOR")),
                TestJwt.bearer(TestJwt.withRolesClaim(ADMIN_ID, List.of())),
                TestJwt.bearer(TestJwt.withRolesClaim(ADMIN_ID, List.of("ADMINISTRADOR", "ADMINISTRADOR"))),
                TestJwt.bearer(TestJwt.withRolesClaim(ADMIN_ID, List.of("SUPERUSUARIO"))),
                TestJwt.bearer(TestJwt.withRolesClaim(ADMIN_ID, "ADMINISTRADOR")),
                "Bearer ",
                "Bearer token-que-no-es-jwt",
                "Basic dXNlcjpjbGF2ZQ==");
    }

    @ParameterizedTest
    @MethodSource("invalidAuthorizations")
    void unJwtInvalidoResponde401(String authorization) throws Exception {
        MvcResult result = mockMvc.perform(get(PATH).param("page", "1").param("size", "20")
                .header(HttpHeaders.AUTHORIZATION, authorization)).andReturn();

        assertError(result, 401, "UNAUTHORIZED", "Credenciales inválidas o ausentes.");
        assertThat(closedOfThisRequest().get("authenticationResult").asText()).isEqualTo("UNAUTHENTICATED");
    }

    @Test
    void unJwtValidoSinAdministradorResponde403YElCierreRegistraAlUsuario() throws Exception {
        String token = TestJwt.valid("cliente-7", "CLIENTE", "EVENT_OWNER");
        MvcResult result = mockMvc.perform(get(PATH).param("page", "1").param("size", "20")
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token))).andReturn();

        assertError(result, 403, "FORBIDDEN", "Permisos insuficientes.");
        List<Row> rows = AuditOutboxRows.read(jdbcTemplate, objectMapper);
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        JsonNode closed = rows.get(1).payload();
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("AUTHENTICATED");
        assertThat(closed.get("userId").asText()).isEqualTo("cliente-7");
        assertThat(closed.get("roles")).extracting(JsonNode::asText).containsExactly("CLIENTE", "EVENT_OWNER");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(403);
        AuditOutboxRows.assertNoneContain(rows, token);
    }

    @Test
    void unAdministradorConsultaYElCierreRegistraAlUsuario() throws Exception {
        JsonNode body = ok(request());

        assertThat(body.get("totalElements").asLong()).isEqualTo(5);
        JsonNode closed = closedOfThisRequest();
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("AUTHENTICATED");
        assertThat(closed.get("userId").asText()).isEqualTo(ADMIN_ID);
        assertThat(closed.get("roles")).extracting(JsonNode::asText).containsExactly("ADMINISTRADOR");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(200);
    }

    @Test
    void laAutenticacionSeEvaluaAntesQueLosParametros() throws Exception {
        assertError(mockMvc.perform(get(PATH).param("page", "0")).andReturn(),
                401, "UNAUTHORIZED", "Credenciales inválidas o ausentes.");
        assertError(mockMvc.perform(get(PATH).param("page", "0").header(HttpHeaders.AUTHORIZATION,
                        TestJwt.bearer(TestJwt.valid("cliente-7", "CLIENTE")))).andReturn(),
                403, "FORBIDDEN", "Permisos insuficientes.");
    }

    // ---------------------------------------------------------------- validación

    static Stream<org.junit.jupiter.params.provider.Arguments> invalidParameters() {
        return Stream.of(
                arguments("page ausente", (UnaryOperator<MockHttpServletRequestBuilder>) r -> r.param("size", "20")),
                arguments("size ausente", (UnaryOperator<MockHttpServletRequestBuilder>) r -> r.param("page", "1")),
                arguments("page cero", query("page", "0")),
                arguments("size cero", query("size", "0")),
                arguments("page negativo", query("page", "-1")),
                arguments("page no numérico", query("page", "uno")),
                arguments("size decimal", query("size", "1.5")),
                arguments("page vacío", query("page", "")),
                arguments("page fuera de int", query("page", "2147483648")),
                arguments("size fuera de int", query("size", "99999999999")),
                arguments("page repetido", (UnaryOperator<MockHttpServletRequestBuilder>) r ->
                        r.param("page", "1", "2").param("size", "20")),
                arguments("from sin desplazamiento", query("from", "2026-12-01T00:00:00")),
                arguments("from solo fecha", query("from", "2026-12-01")),
                arguments("to inválido", query("to", "mañana")),
                arguments("from posterior a to", (UnaryOperator<MockHttpServletRequestBuilder>) r ->
                        r.param("page", "1").param("size", "20").param("from", "2026-12-31T00:00:00-03:00")
                                .param("to", "2026-12-01T00:00:00-03:00")),
                arguments("service desconocido", query("service", "otro")),
                arguments("service vacío", query("service", "")),
                arguments("httpStatus no numérico", query("httpStatus", "ok")),
                arguments("httpStatus bajo", query("httpStatus", "99")),
                arguments("httpStatus alto", query("httpStatus", "600")),
                arguments("httpStatus vacío", query("httpStatus", "")),
                arguments("userId en blanco", query("userId", "  ")),
                arguments("correlationId vacío", query("correlationId", "")),
                arguments("service repetido", (UnaryOperator<MockHttpServletRequestBuilder>) r ->
                        r.param("page", "1").param("size", "20").param("service", "identity", "events")));
    }

    /** {@code page=1&size=20} con {@code name=value}, que reemplaza el valor base si es page o size. */
    private static UnaryOperator<MockHttpServletRequestBuilder> query(String name, String value) {
        return r -> {
            if (!"page".equals(name)) {
                r.param("page", "1");
            }
            if (!"size".equals(name)) {
                r.param("size", "20");
            }
            return r.param(name, value);
        };
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidParameters")
    void unParametroInvalidoResponde400(String caso, UnaryOperator<MockHttpServletRequestBuilder> parameters)
            throws Exception {
        MvcResult result = mockMvc.perform(parameters.apply(get(PATH).header(HttpHeaders.AUTHORIZATION, ADMIN)))
                .andReturn();

        assertError(result, 400, "INVALID_REQUEST", "Solicitud inválida.");
    }

    @Test
    void losParametrosQueElContratoNoDefineSeIgnoran() throws Exception {
        JsonNode body = ok(request().param("orden", "asc").param("extra", "1", "2"));

        assertThat(body.get("totalElements").asLong()).isEqualTo(5);
    }

    // ---------------------------------------------------------------- respuesta, orden y paginación

    @Test
    void sinFiltrosDevuelveEventosIndependientesDelMasRecienteAlMasAntiguo() throws Exception {
        JsonNode body = ok(request());

        assertThat(fieldNames(body)).containsExactly("content", "page", "size", "totalElements", "totalPages");
        assertThat(keys(body)).containsExactly("C:CIERRE", "B:CIERRE", "B:INICIADA", "A:CIERRE", "A:INICIADA");
        assertThat(body.get("page").asInt()).isEqualTo(1);
        assertThat(body.get("size").asInt()).isEqualTo(20);
        assertThat(body.get("totalElements").asLong()).isEqualTo(5);
        assertThat(body.get("totalPages").asLong()).isEqualTo(1);
    }

    @Test
    void cadaTipoDeEventoTieneSusCamposContractuales() throws Exception {
        JsonNode content = ok(request()).get("content");

        JsonNode started = content.get(2);
        assertThat(fieldNames(started))
                .containsExactly("correlationId", "eventType", "service", "occurredAt", "method", "path");
        assertThat(started.get("correlationId").asText()).isEqualTo("B");
        assertThat(started.get("service").asText()).isEqualTo("events");
        assertThat(started.get("occurredAt").asText()).isEqualTo("2026-12-10T09:00:00-03:00");
        assertThat(started.get("method").asText()).isEqualTo("POST");
        assertThat(started.get("path").asText()).isEqualTo("/api/v1/events");

        JsonNode closedWithUser = content.get(1);
        assertThat(fieldNames(closedWithUser)).containsExactly("correlationId", "eventType", "service", "occurredAt",
                "parentCorrelationId", "userId", "roles", "authenticationResult", "httpStatus", "durationMs");
        assertThat(closedWithUser.get("parentCorrelationId").asText()).isEqualTo("p-1");
        assertThat(closedWithUser.get("userId").asText()).isEqualTo("u2");
        assertThat(closedWithUser.get("roles")).extracting(JsonNode::asText).containsExactly("EVENT_OWNER");
        assertThat(closedWithUser.get("authenticationResult").asText()).isEqualTo("AUTHENTICATED");
        assertThat(closedWithUser.get("httpStatus").asInt()).isEqualTo(201);
        assertThat(closedWithUser.get("durationMs").asLong()).isEqualTo(2000);

        JsonNode closedWithoutUser = content.get(0);
        assertThat(fieldNames(closedWithoutUser)).containsExactly("correlationId", "eventType", "service",
                "occurredAt", "parentCorrelationId", "authenticationResult", "httpStatus", "durationMs");
        assertThat(closedWithoutUser.get("parentCorrelationId").isNull()).as("null explícito sin padre").isTrue();
        assertThat(closedWithoutUser.get("occurredAt").asText()).isEqualTo("2026-12-20T12:00:00-03:00");
    }

    @Test
    void paginaYCalculaLosMetadatosDelConjuntoCompleto() throws Exception {
        List<String> seen = new ArrayList<>();
        for (int page = 1; page <= 3; page++) {
            JsonNode body = ok(request(page, 2));
            assertThat(body.get("page").asInt()).isEqualTo(page);
            assertThat(body.get("size").asInt()).isEqualTo(2);
            assertThat(body.get("totalElements").asLong()).isEqualTo(5);
            assertThat(body.get("totalPages").asLong()).isEqualTo(3);
            seen.addAll(keys(body));
        }
        assertThat(seen).containsExactly("C:CIERRE", "B:CIERRE", "B:INICIADA", "A:CIERRE", "A:INICIADA");

        JsonNode beyond = ok(request(4, 2));
        assertThat(beyond.get("content")).isEmpty();
        assertThat(beyond.get("page").asInt()).isEqualTo(4);
        assertThat(beyond.get("totalElements").asLong()).isEqualTo(5);
        assertThat(beyond.get("totalPages").asLong()).isEqualTo(3);

        JsonNode far = ok(request(Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertThat(far.get("content")).as("el offset no desborda").isEmpty();
        assertThat(far.get("totalPages").asLong()).isEqualTo(1);
    }

    @Test
    void sinCoincidenciasDevuelveTotalPagesCero() throws Exception {
        JsonNode body = ok(request().param("correlationId", "inexistente"));

        assertThat(body.get("content")).isEmpty();
        assertThat(body.get("totalElements").asLong()).isZero();
        assertThat(body.get("totalPages").asLong()).isZero();
    }

    @Test
    void elDesempateDeEventosSimultaneosEsEstableEntrePaginas() throws Exception {
        jdbcTemplate.update("DELETE FROM audit_logs");
        String instant = "2026-12-05T08:00:00-03:00";
        started("00000000-0000-4000-8000-0000000000a1", "D1", "identity", instant, "GET", "/a");
        started("00000000-0000-4000-8000-0000000000a3", "D3", "identity", instant, "GET", "/c");
        started("00000000-0000-4000-8000-0000000000a2", "D2", "identity", instant, "GET", "/b");

        List<String> seen = new ArrayList<>();
        for (int page = 1; page <= 3; page++) {
            seen.addAll(keys(ok(request(page, 1))));
        }
        assertThat(seen).containsExactly("D3:INICIADA", "D2:INICIADA", "D1:INICIADA");
    }

    // ---------------------------------------------------------------- filtros

    @Test
    void filtraPorServicio() throws Exception {
        assertThat(keys(ok(request().param("service", "events")))).containsExactly("B:CIERRE", "B:INICIADA");
    }

    @Test
    void filtraPorEstadoHttpSoloSobreCierres() throws Exception {
        assertThat(keys(ok(request().param("httpStatus", "201")))).containsExactly("B:CIERRE");
    }

    @Test
    void filtraPorUsuarioSoloSobreCierres() throws Exception {
        assertThat(keys(ok(request().param("userId", "u1")))).containsExactly("A:CIERRE");
    }

    @Test
    void filtraPorCorrelationId() throws Exception {
        assertThat(keys(ok(request().param("correlationId", "A")))).containsExactly("A:CIERRE", "A:INICIADA");
    }

    @Test
    void filtraPorRangoInclusivoDeFechas() throws Exception {
        assertThat(keys(ok(request().param("from", "2026-12-10T09:00:00-03:00")
                .param("to", "2026-12-10T09:00:02-03:00"))))
                .as("ambos extremos incluidos").containsExactly("B:CIERRE", "B:INICIADA");
        assertThat(keys(ok(request().param("from", "2026-12-10T12:00:01Z"))))
                .as("desplazamiento Z, solo desde").containsExactly("C:CIERRE", "B:CIERRE");
        assertThat(keys(ok(request().param("to", "2026-12-01T13:00:01Z"))))
                .as("solo hasta, extremo incluido").containsExactly("A:CIERRE", "A:INICIADA");
        assertThat(keys(ok(request().param("to", "2026-12-01T13:00:00Z"))))
                .as("un segundo antes excluye el CIERRE").containsExactly("A:INICIADA");
    }

    @Test
    void combinaFiltros() throws Exception {
        JsonNode body = ok(request().param("service", "identity").param("correlationId", "A")
                .param("httpStatus", "200").param("userId", "u1")
                .param("from", "2026-12-01T00:00:00-03:00").param("to", "2026-12-31T23:59:59-03:00"));

        assertThat(keys(body)).containsExactly("A:CIERRE");
        assertThat(body.get("totalElements").asLong()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- utilidades

    private MockHttpServletRequestBuilder request() {
        return request(1, 20);
    }

    private MockHttpServletRequestBuilder request(int page, int size) {
        return get(PATH).header(HttpHeaders.AUTHORIZATION, ADMIN)
                .param("page", String.valueOf(page)).param("size", String.valueOf(size));
    }

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private void assertError(MvcResult result, int status, String code, String message) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(fieldNames(body)).containsExactly("code", "message", "correlationId");
        assertThat(body.get("code").asText()).isEqualTo(code);
        assertThat(body.get("message").asText()).isEqualTo(message);
        assertThat(body.get("correlationId").asText())
                .as("correlationId de la solicitud actual").isEqualTo(closedOfThisRequestCorrelationId());
    }

    /** CIERRE de la última solicitud (la outbox se vacía antes de cada caso y cada caso hace una por vez). */
    private JsonNode closedOfThisRequest() {
        List<Row> rows = AuditOutboxRows.read(jdbcTemplate, objectMapper);
        return rows.get(rows.size() - 1).payload();
    }

    private String closedOfThisRequestCorrelationId() {
        return closedOfThisRequest().get("correlationId").asText();
    }

    private static List<String> keys(JsonNode body) {
        List<String> keys = new ArrayList<>();
        body.get("content").forEach(event ->
                keys.add(event.get("correlationId").asText() + ":" + event.get("eventType").asText()));
        return keys;
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private void started(String id, String correlationId, String service, String occurredAt, String method,
                         String path) {
        jdbcTemplate.update("INSERT INTO audit_logs (id, correlation_id, event_type, service, occurred_at, method, "
                        + "path) VALUES (?::uuid, ?, 'INICIADA', ?, ?, ?, ?)", id, correlationId, service,
                timestamp(occurredAt), method, path);
    }

    private void closed(String id, String correlationId, String service, String occurredAt, String parent,
                        String userId, String roles, String authenticationResult, int httpStatus, long durationMs) {
        jdbcTemplate.update("INSERT INTO audit_logs (id, correlation_id, event_type, service, occurred_at, "
                        + "parent_correlation_id, user_id, roles, authentication_result, http_status, duration_ms) "
                        + "VALUES (?::uuid, ?, 'CIERRE', ?, ?, ?, ?, ?, ?, ?, ?)", id, correlationId, service,
                timestamp(occurredAt), parent, userId, roles, authenticationResult, httpStatus, durationMs);
    }

    private static Timestamp timestamp(String isoOffsetDateTime) {
        return Timestamp.from(OffsetDateTime.parse(isoOffsetDateTime).toInstant());
    }
}
