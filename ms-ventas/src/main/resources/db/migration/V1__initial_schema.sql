-- Sales and Inventory Schema
-- Initial migration for inventory management, purchases, and tickets

-- Inventory configurations
-- Stores the operational inventory version for each event
CREATE TABLE inventory_configurations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id VARCHAR(255) NOT NULL,
    configuration_version INTEGER NOT NULL,
    sales_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    closed BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(event_id, configuration_version)
);

-- Inventory zones
-- Stores zone/section information for a specific configuration
CREATE TABLE inventory_zones (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    inventory_id UUID NOT NULL REFERENCES inventory_configurations(id) ON DELETE CASCADE,
    event_id VARCHAR(255) NOT NULL,
    configuration_version INTEGER NOT NULL,
    zone_id VARCHAR(255) NOT NULL,
    price_ars NUMERIC(19, 2) NOT NULL,
    zone_type VARCHAR(50) NOT NULL,
    capacity INTEGER,
    available_capacity INTEGER,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(event_id, configuration_version, zone_id),
    CHECK (capacity IS NULL OR capacity >= 0),
    CHECK (available_capacity IS NULL OR available_capacity >= 0),
    CHECK (capacity IS NULL OR available_capacity IS NULL OR available_capacity <= capacity)
);

-- Numbered seats
-- Tracks all seats for NUMBERED zones with their availability status
CREATE TABLE numbered_seats (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    zone_id UUID NOT NULL REFERENCES inventory_zones(id) ON DELETE CASCADE,
    event_id VARCHAR(255) NOT NULL,
    configuration_version INTEGER NOT NULL,
    zone_code VARCHAR(255) NOT NULL,
    seat_number INTEGER NOT NULL,
    available BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(event_id, configuration_version, zone_code, seat_number)
);

-- Initialization history
-- Records all initialization attempts for an event configuration
CREATE TABLE initialization_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id VARCHAR(255) NOT NULL,
    configuration_version INTEGER NOT NULL,
    attempt_id VARCHAR(255) NOT NULL,
    retry_number INTEGER NOT NULL DEFAULT 0,
    correlation_id VARCHAR(255) NOT NULL,
    status VARCHAR(50) NOT NULL,
    reason VARCHAR(100),
    message TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(event_id, configuration_version, attempt_id, retry_number)
);

-- Purchases
-- Records confirmed purchases with their totals and metadata
CREATE TABLE purchases (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    purchase_id VARCHAR(255) NOT NULL UNIQUE,
    client_id VARCHAR(255) NOT NULL,
    event_id VARCHAR(255) NOT NULL,
    configuration_version INTEGER NOT NULL,
    total_paid NUMERIC(19, 2) NOT NULL,
    purchased_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Tickets
-- Records issued tickets with their historical snapshot data
CREATE TABLE tickets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    ticket_id VARCHAR(255) NOT NULL UNIQUE,
    purchase_id UUID NOT NULL REFERENCES purchases(id) ON DELETE CASCADE,
    event_id VARCHAR(255) NOT NULL,
    configuration_version INTEGER NOT NULL,
    zone_id VARCHAR(255) NOT NULL,
    seat_number INTEGER,
    event_name VARCHAR(255) NOT NULL,
    event_date_time TIMESTAMP WITH TIME ZONE NOT NULL,
    location VARCHAR(255) NOT NULL,
    price_paid NUMERIC(19, 2) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Idempotency keys
-- Tracks purchase requests to ensure idempotence
CREATE TABLE idempotency_keys (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id VARCHAR(255) NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    request_content TEXT NOT NULL,
    response_status VARCHAR(50) NOT NULL,
    response_content TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(client_id, idempotency_key)
);

-- Outbox for publishing events to RabbitMQ
-- Persists responses and audit events to be published asynchronously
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
CREATE INDEX idx_inventory_configurations_event_id ON inventory_configurations(event_id);
CREATE INDEX idx_inventory_zones_inventory_id ON inventory_zones(inventory_id);
CREATE INDEX idx_inventory_zones_event_config ON inventory_zones(event_id, configuration_version);
CREATE INDEX idx_numbered_seats_zone_id ON numbered_seats(zone_id);
CREATE INDEX idx_numbered_seats_event_config ON numbered_seats(event_id, configuration_version);
CREATE INDEX idx_initialization_history_event_config ON initialization_history(event_id, configuration_version);
CREATE INDEX idx_initialization_history_correlation_id ON initialization_history(correlation_id);
CREATE INDEX idx_purchases_client_id ON purchases(client_id);
CREATE INDEX idx_purchases_event_id ON purchases(event_id);
CREATE INDEX idx_purchases_purchased_at ON purchases(purchased_at DESC);
CREATE INDEX idx_tickets_purchase_id ON tickets(purchase_id);
CREATE INDEX idx_tickets_event_id ON tickets(event_id);
CREATE INDEX idx_tickets_client_zone_seat ON tickets(event_id, zone_id, seat_number);
CREATE UNIQUE INDEX idx_tickets_unique_numbered_seat ON tickets(event_id, configuration_version, zone_id, seat_number) WHERE seat_number IS NOT NULL;
CREATE INDEX idx_idempotency_keys_client_key ON idempotency_keys(client_id, idempotency_key);
CREATE INDEX idx_outbox_correlation_id ON outbox(correlation_id);
CREATE INDEX idx_outbox_event_id ON outbox(event_id);
CREATE INDEX idx_outbox_published ON outbox(published);
CREATE INDEX idx_outbox_created_at ON outbox(created_at);
