-- Identity and Access Management Schema
-- Initial migration for user authentication and authorization

-- Users table
-- Stores user accounts with authentication and role information
CREATE TABLE users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- User roles table (supporting multiple roles per user)
-- Roles: CLIENTE, EVENT_OWNER, ADMINISTRADOR
CREATE TABLE user_roles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role VARCHAR(50) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(user_id, role)
);

-- Outbox for audit events
-- Stores INICIADA and CIERRE events to be published to RabbitMQ
CREATE TABLE audit_outbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    correlation_id VARCHAR(255) NOT NULL,
    event_type VARCHAR(20) NOT NULL,
    event_payload TEXT NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(correlation_id, event_type)
);

-- Indices
CREATE INDEX idx_users_email ON users(email);
CREATE INDEX idx_user_roles_user_id ON user_roles(user_id);
CREATE INDEX idx_user_roles_role ON user_roles(role);
CREATE INDEX idx_audit_outbox_correlation_id ON audit_outbox(correlation_id);
CREATE INDEX idx_audit_outbox_published ON audit_outbox(published);
CREATE INDEX idx_audit_outbox_created_at ON audit_outbox(created_at);
