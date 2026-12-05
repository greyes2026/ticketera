-- Add fields for concurrent idempotency tracking
ALTER TABLE idempotency_keys ADD COLUMN processing_correlation_id VARCHAR(255);
ALTER TABLE idempotency_keys ADD COLUMN processing_started_at TIMESTAMP WITH TIME ZONE;

-- Create index for finding ongoing processing requests
CREATE INDEX idx_idempotency_keys_processing ON idempotency_keys(client_id, idempotency_key) WHERE response_status = 'PROCESSING';
