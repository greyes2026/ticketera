package com.ticketera.identidad.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Persiste eventos de auditoría en la outbox local ({@code audit_outbox}), cada uno en su propia
 * transacción, independiente de la lógica de negocio de la solicitud.
 */
@Component
public class AuditOutboxWriter {

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate ownTransaction;

    public AuditOutboxWriter(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void insert(String correlationId, String eventType, String payload) {
        ownTransaction.executeWithoutResult(status -> jdbcTemplate.update(
                "INSERT INTO audit_outbox (correlation_id, event_type, event_payload) VALUES (?, ?, ?)",
                correlationId, eventType, payload));
    }
}
