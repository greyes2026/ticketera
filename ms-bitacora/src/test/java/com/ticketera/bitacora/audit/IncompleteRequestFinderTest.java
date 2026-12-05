package com.ticketera.bitacora.audit;

import com.ticketera.bitacora.audit.IncompleteRequestFinder.IncompleteRequest;
import com.ticketera.bitacora.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Tarea 4.4: identificación de solicitudes incompletas sobre {@code audit_logs} (PostgreSQL real). Los instantes
 * son fijos y se pasan explícitamente, así que la prueba no depende del reloj ni espera.
 */
class IncompleteRequestFinderTest extends AbstractIntegrationTest {

    static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-20T12:00:00-03:00");
    static final Duration THRESHOLD = Duration.ofMinutes(5);

    @Autowired
    private IncompleteRequestFinder finder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext context;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM audit_logs");
    }

    @Test
    void usaElUmbralConfiguradoYEnPruebasNoProgramaElAviso() {
        assertThat(finder.threshold()).isEqualTo(THRESHOLD);
        assertThat(context.getBeanProvider(IncompleteRequestScheduling.class).getIfAvailable())
                .as("audit.incomplete.enabled=false en AbstractIntegrationTest").isNull();
    }

    @Test
    void unaIniciadaSinCierreQueSuperaElUmbralEsIncompleta() {
        OffsetDateTime occurredAt = NOW.minus(THRESHOLD).minusNanos(1_000);
        started(jdbcTemplate, "A", "identity", occurredAt, NOW.minusMinutes(5));

        List<IncompleteRequest> incomplete = finder.findIncomplete(NOW);

        assertThat(incomplete).hasSize(1);
        IncompleteRequest request = incomplete.get(0);
        assertThat(request.correlationId()).isEqualTo("A");
        assertThat(request.service()).isEqualTo("identity");
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/api/v1/users");
        assertThat(request.occurredAt().toInstant()).isEqualTo(occurredAt.toInstant());
    }

    @Test
    void enElUmbralOAntesDeSuperarloNoEsIncompleta() {
        started(jdbcTemplate, "EN-EL-UMBRAL", "identity", NOW.minus(THRESHOLD), NOW.minus(THRESHOLD));
        started(jdbcTemplate, "RECIENTE", "identity", NOW.minusMinutes(1), NOW.minusMinutes(1));

        assertThat(finder.findIncomplete(NOW)).isEmpty();
    }

    @Test
    void conCierreNoEsIncompletaAunqueElCierreHayaLlegadoAntes() {
        closed(jdbcTemplate, "CIERRE-PRIMERO", "events", NOW.minusMinutes(9), NOW.minusMinutes(10));
        started(jdbcTemplate, "CIERRE-PRIMERO", "events", NOW.minusMinutes(10), NOW.minusMinutes(9));
        started(jdbcTemplate, "EN-ORDEN", "events", NOW.minusMinutes(10), NOW.minusMinutes(10));
        closed(jdbcTemplate, "EN-ORDEN", "events", NOW.minusMinutes(9), NOW.minusMinutes(9));

        assertThat(finder.findIncomplete(NOW)).isEmpty();
    }

    @Test
    void elCierreDeOtraSolicitudNoLaCompleta() {
        started(jdbcTemplate, "SIN-CIERRE", "sales", NOW.minusMinutes(10), NOW.minusMinutes(10));
        closed(jdbcTemplate, "OTRA", "sales", NOW.minusMinutes(9), NOW.minusMinutes(9));

        assertThat(finder.findIncomplete(NOW)).extracting(IncompleteRequest::correlationId)
                .containsExactly("SIN-CIERRE");
    }

    @Test
    void unCierreSinInicioNoSeIdentificaComoIncompleto() {
        closed(jdbcTemplate, "SOLO-CIERRE", "identity", NOW.minusMinutes(10), NOW.minusMinutes(10));

        assertThat(finder.findIncomplete(NOW)).isEmpty();
    }

    @Test
    void identificaLasDeTodosLosServiciosDeLaMasAntiguaALaMasReciente() {
        started(jdbcTemplate, "S3", "sales", NOW.minusMinutes(20), NOW.minusMinutes(20));
        started(jdbcTemplate, "S1", "identity", NOW.minusHours(2), NOW.minusHours(2));
        started(jdbcTemplate, "S4", "audit", NOW.minusMinutes(6), NOW.minusMinutes(6));
        started(jdbcTemplate, "S2", "events", NOW.minusHours(1), NOW.minusHours(1));

        assertThat(finder.findIncomplete(NOW)).extracting(IncompleteRequest::correlationId, IncompleteRequest::service)
                .containsExactly(tuple("S1", "identity"), tuple("S2", "events"), tuple("S3", "sales"),
                        tuple("S4", "audit"));
    }

    /** 2c.5: el cierre se confirma leyendo el CIERRE registrado, también por encima del tamaño de lote. */
    @Test
    void confirmaComoCerradasSoloLasQueTienenCierreRegistrado() {
        started(jdbcTemplate, "SOLO-INICIO", "identity", NOW.minusMinutes(10), NOW.minusMinutes(10));
        started(jdbcTemplate, "CERRADA", "identity", NOW.minusMinutes(10), NOW.minusMinutes(10));
        closed(jdbcTemplate, "CERRADA", "identity", NOW.minusMinutes(9), NOW.minusMinutes(9));
        closed(jdbcTemplate, "SOLO-CIERRE", "events", NOW.minusMinutes(9), NOW.minusMinutes(9));
        List<String> ids = new ArrayList<>(List.of("SOLO-INICIO", "CERRADA", "DESCONOCIDA"));
        for (int i = 0; i < IncompleteRequestFinder.CLOSED_BATCH; i++) {
            ids.add("RELLENO-" + i);
        }
        ids.add("SOLO-CIERRE");

        assertThat(finder.findClosed(ids)).containsExactlyInAnyOrder("CERRADA", "SOLO-CIERRE");
        assertThat(finder.findClosed(List.of())).isEmpty();
    }

    static void started(JdbcTemplate jdbcTemplate, String correlationId, String service, OffsetDateTime occurredAt,
                        OffsetDateTime createdAt) {
        jdbcTemplate.update("INSERT INTO audit_logs (correlation_id, event_type, service, occurred_at, method, path, "
                        + "created_at) VALUES (?, 'INICIADA', ?, ?, 'GET', '/api/v1/users', ?)", correlationId, service,
                timestamp(occurredAt), timestamp(createdAt));
    }

    static void closed(JdbcTemplate jdbcTemplate, String correlationId, String service, OffsetDateTime occurredAt,
                       OffsetDateTime createdAt) {
        jdbcTemplate.update("INSERT INTO audit_logs (correlation_id, event_type, service, occurred_at, "
                        + "authentication_result, http_status, duration_ms, created_at) "
                        + "VALUES (?, 'CIERRE', ?, ?, 'NOT_REQUIRED', 200, 3, ?)", correlationId, service,
                timestamp(occurredAt), timestamp(createdAt));
    }

    private static Timestamp timestamp(OffsetDateTime value) {
        return Timestamp.from(value.toInstant());
    }
}
