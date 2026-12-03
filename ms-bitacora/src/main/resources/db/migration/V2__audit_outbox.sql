-- Outbox local de Bitácora para los eventos INICIADA y CIERRE de sus propias solicitudes HTTP
-- (servicio emisor "audit"). Bitácora sigue el mismo flujo que los demás servicios: persistencia local
-- y replicación asíncrona (tarea 4.2), con ACK en la cola audit.audit.ack.
CREATE TABLE audit_outbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    correlation_id VARCHAR(255) NOT NULL,
    event_type VARCHAR(20) NOT NULL,
    event_payload TEXT NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(correlation_id, event_type)
);

CREATE INDEX idx_audit_outbox_correlation_id ON audit_outbox(correlation_id);
CREATE INDEX idx_audit_outbox_published ON audit_outbox(published);
CREATE INDEX idx_audit_outbox_created_at ON audit_outbox(created_at);
