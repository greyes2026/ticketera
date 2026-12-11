ALTER TABLE events
    ADD COLUMN activation_status VARCHAR(50),
    ADD COLUMN activation_attempt_id VARCHAR(255),
    ADD COLUMN activation_retry_number INTEGER,
    ADD COLUMN activation_reason VARCHAR(100),
    ADD COLUMN activation_message TEXT;