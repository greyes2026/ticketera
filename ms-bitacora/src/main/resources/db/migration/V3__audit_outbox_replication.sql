-- Replicación asíncrona de la outbox de auditoría (tarea 4.2, lado emisor). Bitácora actúa aquí como un
-- servicio emisor más ("audit"): sus propias solicitudes HTTP se replican igual y reciben el ACK en
-- audit.audit.ack. No afecta audit_logs ni ack_outbox (persistencia central y envío de ACK, tarea 4.3).
--
-- centralized_at: momento en que llegó el ACK de aplicación de Bitácora. Es la única fuente de verdad de que
--   el evento quedó centralizado (contratos-v2.md:423); mientras sea NULL el evento sigue pendiente.
-- last_attempt_at: último intento de publicación, confirmado o no por RabbitMQ. Solo programa el próximo
--   reenvío; la confirmación del broker no retira el evento de la outbox (contratos-v2.md:433).
--
-- Se elimina published: ningún código lo leía ni lo escribía, y su nombre podía confundirse con la
-- confirmación del broker o con el ACK de Bitácora.
ALTER TABLE audit_outbox
    ADD COLUMN centralized_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN last_attempt_at TIMESTAMP WITH TIME ZONE;

DROP INDEX idx_audit_outbox_published;
ALTER TABLE audit_outbox DROP COLUMN published;

-- Selección de pendientes del retransmisor, en orden de creación.
CREATE INDEX idx_audit_outbox_pending ON audit_outbox (created_at) WHERE centralized_at IS NULL;
