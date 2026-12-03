package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.bitacora.audit.AuditOutboxRows.Row;
import com.ticketera.bitacora.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Tarea 4.1 en Bitácora: INICIADA antes de la seguridad y CIERRE al terminar, en la outbox local. */
@Import(RequestProbe.class)
class HttpAuditTrailTest extends AbstractIntegrationTest {

    private static final String FAKE_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.firma-falsa";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void clean() {
        jdbcTemplate.update("DELETE FROM audit_outbox");
        RequestProbe.reset();
    }

    @Test
    void solicitudRechazadaPorSeguridadRegistraInicioYCierreConElMismoCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/admin/audit-logs")).andExpect(status().isUnauthorized());

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        JsonNode started = rows.get(0).payload();
        assertThat(AuditOutboxRows.fieldNames(started)).containsExactlyElementsOf(AuditOutboxRows.STARTED_FIELDS);
        assertThat(started.get("method").asText()).isEqualTo("GET");
        assertThat(started.get("path").asText()).isEqualTo("/api/v1/admin/audit-logs");

        JsonNode closed = rows.get(1).payload();
        assertThat(AuditOutboxRows.fieldNames(closed)).containsExactlyElementsOf(AuditOutboxRows.CLOSED_FIELDS);
        assertThat(closed.get("parentCorrelationId").isNull()).isTrue();
        assertThat(closed.get("authenticationResult").asText()).isEqualTo("UNAUTHENTICATED");
        assertThat(closed.get("httpStatus").asInt()).isEqualTo(401);
        assertThat(closed.get("durationMs").asLong()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void inicioSePersisteAntesDeLaSeguridad() throws Exception {
        mockMvc.perform(get("/api/v1/admin/audit-logs")).andExpect(status().isUnauthorized());

        assertThat(RequestProbe.REACHED.get()).isEqualTo(1);
        assertThat(RequestProbe.STARTED_PERSISTED_BEFORE_SECURITY.get()).isTrue();
    }

    @Test
    void cadaSolicitudTieneSuPropioCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/admin/audit-logs")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/audit-logs")).andExpect(status().isUnauthorized());

        assertThat(rows().stream().map(Row::correlationId).distinct()).hasSize(2);
    }

    @Test
    void noRegistraQueryCuerpoTokensNiCredencialesBasic() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/admin/audit-logs?email={email}&token={token}",
                        "cliente@ticketera.test", "secreto-de-query")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + FAKE_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"Clave-Del-Cuerpo-1\"}"))
                .andReturn();

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(rows.get(0).payload().get("path").asText()).isEqualTo("/api/v1/admin/audit-logs");
        assertThat(rows.get(1).payload().get("httpStatus").asInt()).isEqualTo(result.getResponse().getStatus());
        assertThat(rows.get(1).payload().get("authenticationResult").asText()).isEqualTo("UNAUTHENTICATED");
        AuditOutboxRows.assertNoneContain(rows, "cliente@ticketera.test", "secreto-de-query",
                "Clave-Del-Cuerpo-1", "password", FAKE_TOKEN);

        jdbcTemplate.update("DELETE FROM audit_outbox");
        mockMvc.perform(get("/api/v1/admin/audit-logs").header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpjbGF2ZQ=="))
                .andExpect(status().isUnauthorized());
        List<Row> basic = rows();
        AuditOutboxRows.assertStartedAndClosedPair(basic);
        assertThat(basic.get(1).payload().get("authenticationResult").asText())
                .as("HTTP Basic está deshabilitado").isEqualTo("UNAUTHENTICATED");
        AuditOutboxRows.assertNoneContain(basic, "dXNlcjpjbGF2ZQ==");
    }

    @Test
    void parametrosDeRutaNoSeRegistranEnPath() throws Exception {
        mockMvc.perform(get("/api/v1/admin/audit-logs;jsessionid=SESION-SECRETA-123?page=1")).andReturn();

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(rows.get(0).payload().get("path").asText()).isEqualTo("/api/v1/admin/audit-logs");
        AuditOutboxRows.assertNoneContain(rows, "SESION-SECRETA-123", "jsessionid");
    }

    @Test
    void excepcionNoControladaRegistraCierreCon500() {
        assertThatThrownBy(() -> mockMvc.perform(get(RequestProbe.FAILING_PATH)))
                .isInstanceOf(IllegalStateException.class).hasMessage("fallo simulado en la solicitud");

        List<Row> rows = rows();
        AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(rows.get(1).payload().get("httpStatus").asInt()).isEqualTo(500);
        AuditOutboxRows.assertNoneContain(rows, "fallo simulado");
    }

    @Test
    void cabeceraDePadreSeIgnora() throws Exception {
        // contratos-v2.md:417: Bitácora no tiene rutas internas, así que se ignora X-Parent-Correlation-Id; genera su
        // propio correlationId y, sin padre validado, parentCorrelationId es null.
        String parent = "3f0c9a1e-0000-4000-8000-000000000001";
        mockMvc.perform(get("/api/v1/admin/audit-logs").header("X-Parent-Correlation-Id", parent))
                .andExpect(status().isUnauthorized());

        List<Row> rows = rows();
        String correlationId = AuditOutboxRows.assertStartedAndClosedPair(rows);
        assertThat(correlationId).isNotEqualTo(parent);
        assertThat(rows.get(1).payload().get("parentCorrelationId").isNull()).isTrue();
        AuditOutboxRows.assertNoneContain(rows, parent);
    }

    private List<Row> rows() {
        return AuditOutboxRows.read(jdbcTemplate, objectMapper);
    }
}
