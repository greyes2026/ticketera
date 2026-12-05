package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Consulta de solo lectura de {@code audit_logs} para la consulta administrativa (tarea 4.3). Cada evento es un
 * elemento independiente (no combina INICIADA y CIERRE), del más reciente al más antiguo; el desempate por
 * {@code id} hace que el orden sea estable entre páginas.
 */
@Component
public class AuditLogQueryRepository {

    private static final Logger log = LoggerFactory.getLogger(AuditLogQueryRepository.class);
    private static final TypeReference<List<String>> ROLES = new TypeReference<>() {
    };

    /** Página de eventos y total de coincidencias antes de paginar. */
    public record Page(List<Map<String, Object>> content, long totalElements) {
    }

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public AuditLogQueryRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public Page find(AuditLogQuery query) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> arguments = new ArrayList<>();
        condition(where, arguments, " AND occurred_at >= ?", query.from());
        condition(where, arguments, " AND occurred_at <= ?", query.to());
        condition(where, arguments, " AND service = ?", query.service());
        condition(where, arguments, " AND http_status = ?", query.httpStatus());
        condition(where, arguments, " AND user_id = ?", query.userId());
        condition(where, arguments, " AND correlation_id = ?", query.correlationId());

        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_logs" + where, Long.class,
                arguments.toArray());
        if (total == null || total == 0 || query.offset() >= total) {
            return new Page(List.of(), total == null ? 0 : total);
        }
        List<Object> pageArguments = new ArrayList<>(arguments);
        pageArguments.add(query.size());
        pageArguments.add(query.offset());
        List<Map<String, Object>> content = jdbcTemplate.query(
                "SELECT correlation_id, event_type, service, occurred_at, method, path, parent_correlation_id, "
                        + "user_id, roles, authentication_result, http_status, duration_ms FROM audit_logs" + where
                        + " ORDER BY occurred_at DESC, id DESC LIMIT ? OFFSET ?",
                eventMapper(), pageArguments.toArray());
        return new Page(content, total);
    }

    private static void condition(StringBuilder where, List<Object> arguments, String clause, Object value) {
        if (value != null) {
            where.append(clause);
            arguments.add(value);
        }
    }

    /**
     * INICIADA lleva {@code method} y {@code path}; CIERRE lleva siempre {@code parentCorrelationId} (aunque sea
     * {@code null}), {@code authenticationResult}, {@code httpStatus} y {@code durationMs}, y {@code userId} y
     * {@code roles} solo si existen. {@code occurredAt} se informa con el desplazamiento -03:00 del contrato.
     */
    private RowMapper<Map<String, Object>> eventMapper() {
        return (rs, rowNum) -> {
            Map<String, Object> event = new LinkedHashMap<>();
            String correlationId = rs.getString("correlation_id");
            String eventType = rs.getString("event_type");
            event.put("correlationId", correlationId);
            event.put("eventType", eventType);
            event.put("service", rs.getString("service"));
            event.put("occurredAt", DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                    rs.getObject("occurred_at", OffsetDateTime.class).atZoneSameInstant(AuditEvents.OFFSET)
                            .toOffsetDateTime()));
            if (AuditEvents.STARTED.equals(eventType)) {
                event.put("method", rs.getString("method"));
                event.put("path", rs.getString("path"));
                return event;
            }
            event.put("parentCorrelationId", rs.getString("parent_correlation_id"));
            String userId = rs.getString("user_id");
            if (userId != null) {
                event.put("userId", userId);
            }
            List<String> roles = roles(rs.getString("roles"), correlationId);
            if (roles != null) {
                event.put("roles", roles);
            }
            event.put("authenticationResult", rs.getString("authentication_result"));
            event.put("httpStatus", rs.getObject("http_status", Integer.class));
            event.put("durationMs", rs.getObject("duration_ms", Long.class));
            return event;
        };
    }

    private List<String> roles(String json, String correlationId) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, ROLES);
        } catch (IOException exception) {
            log.warn("Consulta de auditoría: roles ilegibles en el CIERRE (correlationId={}); se omiten.",
                    correlationId);
            return null;
        }
    }
}
