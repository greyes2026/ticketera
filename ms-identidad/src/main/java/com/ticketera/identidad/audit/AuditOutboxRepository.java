package com.ticketera.identidad.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * Consultas de la replicación de la outbox (tarea 4.2). Cada sentencia se ejecuta por separado, sin una
 * transacción que quede abierta mientras se espera la confirmación de RabbitMQ.
 */
@Component
public class AuditOutboxRepository {

    /** Evento de la outbox todavía no centralizado por Bitácora. */
    public record PendingEvent(UUID id, String correlationId, String eventType, String payload) {
    }

    private final JdbcTemplate jdbcTemplate;

    public AuditOutboxRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Eventos sin ACK de Bitácora que nunca se intentaron publicar o cuyo último intento es anterior o igual a
     * {@code attemptedBefore}, del más antiguo al más reciente.
     */
    public List<PendingEvent> findDue(Instant attemptedBefore, int limit) {
        return jdbcTemplate.query(
                "SELECT id, correlation_id, event_type, event_payload FROM audit_outbox "
                        + "WHERE centralized_at IS NULL AND (last_attempt_at IS NULL OR last_attempt_at <= ?) "
                        + "ORDER BY created_at, id LIMIT ?",
                (rs, rowNum) -> new PendingEvent(rs.getObject("id", UUID.class), rs.getString("correlation_id"),
                        rs.getString("event_type"), rs.getString("event_payload")),
                utc(attemptedBefore), limit);
    }

    /** Registra un intento de publicación, confirmado o no; no cambia el estado de centralización. */
    public void markAttempted(UUID id, Instant attemptedAt) {
        jdbcTemplate.update("UPDATE audit_outbox SET last_attempt_at = ? WHERE id = ?", utc(attemptedAt), id);
    }

    /**
     * Marca como centralizado el evento confirmado por el ACK de Bitácora.
     *
     * @return filas actualizadas: 0 si el evento no está en la outbox (por ejemplo, salió por la publicación
     *         directa de respaldo) o ya estaba centralizado.
     */
    public int markCentralized(String correlationId, String eventType, Instant centralizedAt) {
        return jdbcTemplate.update(
                "UPDATE audit_outbox SET centralized_at = ? "
                        + "WHERE correlation_id = ? AND event_type = ? AND centralized_at IS NULL",
                utc(centralizedAt), correlationId, eventType);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
