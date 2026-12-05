package com.ticketera.bitacora.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Types;
import java.time.OffsetDateTime;

/**
 * Persistencia central de la bitácora (tarea 4.3): un evento lógico por {@code correlationId} y {@code eventType},
 * garantizado por la restricción única de {@code audit_logs} (contratos-v2.md, sección 3).
 */
@Component
public class AuditLogRepository {

    /** Evento recibido de un servicio emisor; los campos que no corresponden a su tipo van en {@code null}. */
    public record AuditLogEntry(String correlationId, String eventType, String service, OffsetDateTime occurredAt,
                                String method, String path, String parentCorrelationId, String userId,
                                String roles, String authenticationResult, Integer httpStatus, Long durationMs) {
    }

    private static final String INSERT_IF_ABSENT = "INSERT INTO audit_logs (correlation_id, event_type, service, "
            + "occurred_at, method, path, parent_correlation_id, user_id, roles, authentication_result, http_status, "
            + "duration_ms) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
            + "ON CONFLICT (correlation_id, event_type) DO NOTHING";

    private static final int[] TYPES = {Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.TIMESTAMP_WITH_TIMEZONE,
            Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.INTEGER,
            Types.BIGINT};

    private final JdbcTemplate jdbcTemplate;

    public AuditLogRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Inserta el evento si todavía no existe. Es una única sentencia en autocommit: cuando retorna, la
     * transacción ya está confirmada.
     *
     * @return {@code true} si lo insertó; {@code false} si ya estaba persistido (duplicado).
     */
    public boolean insertIfAbsent(AuditLogEntry entry) {
        Object[] values = {entry.correlationId(), entry.eventType(), entry.service(), entry.occurredAt(),
                entry.method(), entry.path(), entry.parentCorrelationId(), entry.userId(), entry.roles(),
                entry.authenticationResult(), entry.httpStatus(), entry.durationMs()};
        return jdbcTemplate.update(INSERT_IF_ABSENT, values, TYPES) == 1;
    }
}
