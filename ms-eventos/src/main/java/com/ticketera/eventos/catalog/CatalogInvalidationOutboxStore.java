package com.ticketera.eventos.catalog;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/** Acceso JDBC a {@code catalog_invalidation_outbox}; debe usarse dentro de una transacción. */
@Component
public class CatalogInvalidationOutboxStore {

    // SKIP LOCKED permite varias instancias sin procesar dos veces las mismas filas a la vez.
    static final String LOCK_PENDING_SQL = """
            SELECT id, generation
              FROM catalog_invalidation_outbox
             WHERE processed_at IS NULL
               AND next_attempt_at <= CURRENT_TIMESTAMP
             ORDER BY generation
             LIMIT ?
               FOR UPDATE SKIP LOCKED
            """;
    static final String MARK_PROCESSED_SQL = """
            UPDATE catalog_invalidation_outbox
               SET processed_at = CURRENT_TIMESTAMP, last_error = NULL
             WHERE id = ?
            """;
    static final String MARK_FAILED_SQL = """
            UPDATE catalog_invalidation_outbox
               SET attempts = attempts + 1,
                   next_attempt_at = CURRENT_TIMESTAMP + (? * INTERVAL '1 millisecond'),
                   last_error = ?
             WHERE id = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public CatalogInvalidationOutboxStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<PendingInvalidation> lockPending(int limit) {
        return jdbcTemplate.query(LOCK_PENDING_SQL,
                (rs, rowNum) -> new PendingInvalidation(rs.getLong("id"), rs.getLong("generation")),
                limit);
    }

    public void markProcessed(List<Long> ids) {
        jdbcTemplate.batchUpdate(MARK_PROCESSED_SQL, ids, ids.size(), (ps, id) -> ps.setLong(1, id));
    }

    public void markFailed(List<Long> ids, Duration retryDelay, String error) {
        jdbcTemplate.batchUpdate(MARK_FAILED_SQL, ids, ids.size(), (ps, id) -> {
            ps.setLong(1, retryDelay.toMillis());
            ps.setString(2, error);
            ps.setLong(3, id);
        });
    }

    public record PendingInvalidation(long id, long generation) {
    }
}
