package com.ticketera.bitacora.audit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;

/**
 * Persiste los eventos de auditoría de Bitácora en su outbox local ({@code audit_outbox}), cada uno en su
 * propia transacción, independiente de la lógica de la solicitud.
 *
 * <p>Si {@code audit.outbox.statement-timeout} está definido, cada inserción aplica ese límite con
 * {@code SET LOCAL statement_timeout} dentro de la misma transacción y conexión que el {@code INSERT}: si
 * vence, PostgreSQL cancela la sentencia (SQLState 57014), la transacción se revierte y la falla activa el
 * respaldo de {@link AuditRecorder}. Si no está definido no se ejecuta SQL adicional. No tiene valor por
 * defecto: lo fija la decisión de B1.
 */
@Component
public class AuditOutboxWriter {

    /** Rango válido del límite: {@code statement_timeout} de PostgreSQL es un entero de milisegundos. */
    static final Duration MIN_STATEMENT_TIMEOUT = Duration.ofMillis(1);
    static final Duration MAX_STATEMENT_TIMEOUT = Duration.ofMillis(Integer.MAX_VALUE);

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate ownTransaction;
    /** Límite de la sentencia en milisegundos; {@code null} si no se configuró. */
    private final Long statementTimeoutMillis;

    public AuditOutboxWriter(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager,
                             @Value("${audit.outbox.statement-timeout:#{null}}") Duration statementTimeout) {
        // Se compara la Duration antes de convertirla a milisegundos, para que un valor enorme no desborde.
        if (statementTimeout != null && (statementTimeout.compareTo(MIN_STATEMENT_TIMEOUT) < 0
                || statementTimeout.compareTo(MAX_STATEMENT_TIMEOUT) > 0)) {
            throw new IllegalStateException(
                    "audit.outbox.statement-timeout debe estar entre 1 ms y 2147483647 ms, inclusive.");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.statementTimeoutMillis = statementTimeout == null ? null : statementTimeout.toMillis();
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void insert(String correlationId, String eventType, String payload) {
        ownTransaction.executeWithoutResult(status -> {
            if (statementTimeoutMillis != null) {
                // SET no admite parámetros; el valor es un entero validado al iniciar.
                jdbcTemplate.execute("SET LOCAL statement_timeout = " + statementTimeoutMillis);
            }
            jdbcTemplate.update(
                    "INSERT INTO audit_outbox (correlation_id, event_type, event_payload) VALUES (?, ?, ?)",
                    correlationId, eventType, payload);
        });
    }
}
