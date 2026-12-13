package com.ticketera.bitacora.audit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Identifica solicitudes incompletas en la bitácora central (tarea 4.4, contratos-v2.md, sección 3): una
 * {@code INICIADA} sin {@code CIERRE} con el mismo {@code correlationId} cuyo {@code occurredAt} superó el umbral
 * {@code audit.incomplete.threshold}. Se calcula al leer, sin marcas persistidas: si el {@code CIERRE} llega tarde
 * (o llegó antes que la {@code INICIADA}), la solicitud deja de ser incompleta. La ausencia del cierre no implica
 * que la operación de negocio haya fallado.
 */
@Component
public class IncompleteRequestFinder {

    /** Solicitud con {@code INICIADA} y sin {@code CIERRE} después del umbral. */
    public record IncompleteRequest(String correlationId, String service, OffsetDateTime occurredAt, String method,
                                    String path) {
    }

    private static final String INCOMPLETE = "SELECT s.correlation_id, s.service, s.occurred_at, s.method, s.path "
            + "FROM audit_logs s WHERE s.event_type = 'INICIADA' AND s.occurred_at < ? "
            + "AND NOT EXISTS (SELECT 1 FROM audit_logs c WHERE c.correlation_id = s.correlation_id "
            + "AND c.event_type = 'CIERRE')";
    private static final String ORDER = " ORDER BY s.occurred_at, s.correlation_id";
    private static final String CLOSED = "SELECT DISTINCT correlation_id FROM audit_logs WHERE event_type = 'CIERRE' "
            + "AND correlation_id IN (";
    /** Identificadores por consulta al confirmar cierres, lejos del límite de parámetros de PostgreSQL. */
    static final int CLOSED_BATCH = 1_000;

    private final JdbcTemplate jdbcTemplate;
    private final Duration threshold;

    public IncompleteRequestFinder(JdbcTemplate jdbcTemplate,
                                   @Value("${audit.incomplete.threshold:5m}") Duration threshold) {
        if (threshold == null || threshold.isZero() || threshold.isNegative()) {
            throw new IllegalStateException("audit.incomplete.threshold debe ser una duración positiva.");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.threshold = threshold;
    }

    public Duration threshold() {
        return threshold;
    }

    /** Hora de la base de datos, para que el aviso periódico no dependa del reloj de la aplicación. */
    public OffsetDateTime databaseNow() {
        return jdbcTemplate.queryForObject("SELECT CURRENT_TIMESTAMP", OffsetDateTime.class);
    }

    /** Solicitudes incompletas en el instante {@code now}, de la más antigua a la más reciente. */
    public List<IncompleteRequest> findIncomplete(OffsetDateTime now) {
        return jdbcTemplate.query(INCOMPLETE + ORDER, mapper(), now.minus(threshold));
    }

    /**
     * De los {@code correlationId} dados, los que tienen un {@code CIERRE} registrado en la bitácora. Confirma el
     * cierre leyendo el evento, sin deducirlo de que la solicitud haya dejado de figurar entre las incompletas.
     */
    public Set<String> findClosed(Collection<String> correlationIds) {
        Set<String> closed = new HashSet<>();
        List<String> ids = new ArrayList<>(correlationIds);
        for (int from = 0; from < ids.size(); from += CLOSED_BATCH) {
            List<String> batch = ids.subList(from, Math.min(from + CLOSED_BATCH, ids.size()));
            closed.addAll(jdbcTemplate.queryForList(
                    CLOSED + String.join(", ", Collections.nCopies(batch.size(), "?")) + ")", String.class,
                    batch.toArray()));
        }
        return closed;
    }

    private static RowMapper<IncompleteRequest> mapper() {
        return (rs, rowNum) -> new IncompleteRequest(rs.getString("correlation_id"), rs.getString("service"),
                rs.getObject("occurred_at", OffsetDateTime.class), rs.getString("method"), rs.getString("path"));
    }
}
