-- Audit Logging Schema
-- Initial migration for centralized audit log persistence and querying

-- Audit log events
-- Stores INICIADA and CIERRE events from all services
-- Deduplicates by correlation_id and event_type
CREATE TABLE audit_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    correlation_id VARCHAR(255) NOT NULL,
    event_type VARCHAR(20) NOT NULL,
    service VARCHAR(50) NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    method VARCHAR(10),
    path VARCHAR(255),
    parent_correlation_id VARCHAR(255),
    user_id VARCHAR(255),
    roles TEXT,
    authentication_result VARCHAR(50),
    http_status INTEGER,
    duration_ms BIGINT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(correlation_id, event_type)
);

-- Outbox for publishing ACKs to services
-- ACK contains service, correlation_id, event_type for deduplication confirmation
CREATE TABLE ack_outbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    service VARCHAR(50) NOT NULL,
    correlation_id VARCHAR(255) NOT NULL,
    event_type VARCHAR(20) NOT NULL,
    message_payload TEXT NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMP WITH TIME ZONE,
    UNIQUE(service, correlation_id, event_type)
);

-- Indices
CREATE INDEX idx_audit_logs_correlation_id ON audit_logs(correlation_id);
CREATE INDEX idx_audit_logs_service ON audit_logs(service);
CREATE INDEX idx_audit_logs_occurred_at ON audit_logs(occurred_at DESC);
CREATE INDEX idx_audit_logs_user_id ON audit_logs(user_id);
CREATE INDEX idx_audit_logs_http_status ON audit_logs(http_status);
CREATE INDEX idx_audit_logs_event_type ON audit_logs(event_type);
CREATE INDEX idx_audit_logs_service_occurred_at ON audit_logs(service, occurred_at DESC);
CREATE INDEX idx_ack_outbox_service ON ack_outbox(service);
CREATE INDEX idx_ack_outbox_published ON ack_outbox(published);
CREATE INDEX idx_ack_outbox_created_at ON ack_outbox(created_at);
