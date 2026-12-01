-- Event Management Schema
-- Initial migration for event creation, drafting, and publication management

-- Events table
-- Stores event information with publication state and version management
CREATE TABLE events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id VARCHAR(255) NOT NULL UNIQUE,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    location VARCHAR(255) NOT NULL,
    starts_at TIMESTAMP WITH TIME ZONE NOT NULL,
    owner_id VARCHAR(255) NOT NULL,
    status VARCHAR(50) NOT NULL,
    configuration_version INTEGER,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Event publication tracking
-- Tracks publication attempts, versions, and results for async publication flow
CREATE TABLE event_publications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id VARCHAR(255) NOT NULL REFERENCES events(event_id),
    configuration_version INTEGER NOT NULL,
    attempt_id VARCHAR(255) NOT NULL,
    correlation_id VARCHAR(255) NOT NULL,
    retry_number INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(50) NOT NULL,
    reason VARCHAR(100),
    message TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(event_id, configuration_version, attempt_id, retry_number)
);

-- Outbox for publishing events to RabbitMQ
-- Persists commands to be sent to inventory/sales service
-- and responses to be published to audit service
CREATE TABLE outbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id VARCHAR(255) NOT NULL,
    correlation_id VARCHAR(255) NOT NULL,
    message_type VARCHAR(50) NOT NULL,
    routing_key VARCHAR(255) NOT NULL,
    message_payload TEXT NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMP WITH TIME ZONE
);

-- Indices
CREATE INDEX idx_events_owner_id ON events(owner_id);
CREATE INDEX idx_events_status ON events(status);
CREATE INDEX idx_events_starts_at ON events(starts_at);
CREATE INDEX idx_event_publications_event_id ON event_publications(event_id);
CREATE INDEX idx_event_publications_correlation_id ON event_publications(correlation_id);
CREATE INDEX idx_event_publications_status ON event_publications(status);
CREATE INDEX idx_outbox_correlation_id ON outbox(correlation_id);
CREATE INDEX idx_outbox_event_id ON outbox(event_id);
CREATE INDEX idx_outbox_published ON outbox(published);
CREATE INDEX idx_outbox_created_at ON outbox(created_at);
