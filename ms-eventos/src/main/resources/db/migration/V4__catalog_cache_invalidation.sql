-- Generación global del catálogo público (tarea 2.4).
-- PostgreSQL es la autoridad de la generación: cada mutación que afecta al catálogo
-- la incrementa con UPDATE ... RETURNING en la misma transacción que modifica el evento.
-- El bloqueo de esta única fila serializa los incrementos concurrentes, de modo que no
-- se pierden actualizaciones y el orden de las generaciones coincide con el de los commits.
CREATE TABLE catalog_generation (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    generation BIGINT NOT NULL CHECK (generation >= 0)
);

INSERT INTO catalog_generation (id, generation) VALUES (1, 0);

-- Notificaciones de invalidación hacia Redis, separadas de la outbox de RabbitMQ.
-- Se registran en la misma transacción que la mutación y el incremento de generación,
-- y un scheduler dedicado las propaga con reintentos.
CREATE TABLE catalog_invalidation_outbox (
    id BIGSERIAL PRIMARY KEY,
    generation BIGINT NOT NULL UNIQUE,
    event_id VARCHAR(255) NOT NULL,
    reason VARCHAR(50) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_error VARCHAR(255),
    processed_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_catalog_invalidation_outbox_pending
    ON catalog_invalidation_outbox (next_attempt_at, generation)
    WHERE processed_at IS NULL;
