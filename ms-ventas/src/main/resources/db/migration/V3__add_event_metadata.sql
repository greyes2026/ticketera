-- Add event metadata to inventory configurations
ALTER TABLE inventory_configurations ADD COLUMN event_name VARCHAR(255);
ALTER TABLE inventory_configurations ADD COLUMN starts_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE inventory_configurations ADD COLUMN location VARCHAR(255);
