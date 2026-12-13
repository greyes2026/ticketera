package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Lectura y verificación de filas de {@code audit_outbox} en las pruebas de auditoría. */
final class AuditOutboxRows {

    static final List<String> STARTED_FIELDS =
            List.of("correlationId", "eventType", "service", "occurredAt", "method", "path");
    static final List<String> CLOSED_FIELDS = List.of("correlationId", "parentCorrelationId", "eventType", "service",
            "occurredAt", "authenticationResult", "httpStatus", "durationMs");
    static final List<String> CLOSED_FIELDS_AUTHENTICATED = List.of("correlationId", "parentCorrelationId",
            "eventType", "service", "occurredAt", "userId", "roles", "authenticationResult", "httpStatus", "durationMs");

    record Row(String correlationId, String eventType, String rawPayload, JsonNode payload) {
    }

    private AuditOutboxRows() {
    }

    static List<Row> read(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        return jdbc.query("SELECT correlation_id, event_type, event_payload FROM audit_outbox "
                        + "ORDER BY created_at, CASE event_type WHEN 'INICIADA' THEN 0 ELSE 1 END",
                (rs, n) -> {
                    String raw = rs.getString("event_payload");
                    try {
                        return new Row(rs.getString("correlation_id"), rs.getString("event_type"), raw,
                                objectMapper.readTree(raw));
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                });
    }

    static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        Iterator<String> iterator = node.fieldNames();
        iterator.forEachRemaining(names::add);
        return names;
    }

    /** Un INICIADA seguido de un CIERRE, con el mismo correlationId en columna y payload. */
    static String assertStartedAndClosedPair(List<Row> rows) {
        assertThat(rows).extracting(Row::eventType).containsExactly("INICIADA", "CIERRE");
        String correlationId = rows.get(0).correlationId();
        assertThat(correlationId).matches("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
        for (Row row : rows) {
            assertThat(row.correlationId()).isEqualTo(correlationId);
            assertThat(row.payload().get("correlationId").asText()).isEqualTo(correlationId);
            assertThat(row.payload().get("eventType").asText()).isEqualTo(row.eventType());
            assertThat(row.payload().get("service").asText()).isEqualTo("identity");
            assertThat(row.payload().get("occurredAt").asText()).endsWith("-03:00");
            OffsetDateTime.parse(row.payload().get("occurredAt").asText());
        }
        return correlationId;
    }

    /** Ningún payload contiene los valores indicados (cuerpos, query, contraseñas, tokens). */
    static void assertNoneContain(List<Row> rows, String... sensitiveValues) {
        for (Row row : rows) {
            for (String value : sensitiveValues) {
                assertThat(row.rawPayload()).doesNotContainIgnoringCase(value);
            }
            assertThat(row.rawPayload()).doesNotContain("Bearer", "eyJ", "?");
        }
    }
}
