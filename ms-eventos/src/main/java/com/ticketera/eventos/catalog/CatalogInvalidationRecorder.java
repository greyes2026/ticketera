package com.ticketera.eventos.catalog;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Incrementa {@code catalog_generation} y registra la notificación de invalidación en la
 * transacción de la mutación. Exige una transacción activa: nunca confirma por su cuenta ni
 * accede a Redis.
 */
@Component
public class CatalogInvalidationRecorder {

    static final String INCREMENT_GENERATION_SQL =
            "UPDATE catalog_generation SET generation = generation + 1 WHERE id = 1 RETURNING generation";
    static final String INSERT_NOTIFICATION_SQL =
            "INSERT INTO catalog_invalidation_outbox (generation, event_id, reason) VALUES (?, ?, ?)";

    private final JdbcTemplate jdbcTemplate;

    public CatalogInvalidationRecorder(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Devuelve la nueva generación, que solo es visible para otras transacciones tras el commit. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long record(String eventId, CatalogInvalidationReason reason) {
        // UPDATE atómico sobre una única fila: el bloqueo serializa las mutaciones concurrentes
        // hasta su commit o rollback, sin pérdidas de incrementos ni huecos confirmados.
        Long generation = jdbcTemplate.queryForObject(INCREMENT_GENERATION_SQL, Long.class);
        if (generation == null) {
            throw new IllegalStateException("No se pudo incrementar la generación del catálogo.");
        }
        jdbcTemplate.update(INSERT_NOTIFICATION_SQL, generation, eventId, reason.name());
        return generation;
    }
}
