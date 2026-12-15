package com.ticketera.eventos.catalog;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Lee la generación vigente del catálogo en PostgreSQL, su única autoridad. Dentro de una
 * transacción usa su conexión; fuera de ella, una lectura autocommit.
 */
@Component
public class CatalogGenerationReader {

    static final String CURRENT_GENERATION_SQL = "SELECT generation FROM catalog_generation WHERE id = 1";

    private final JdbcTemplate jdbcTemplate;

    public CatalogGenerationReader(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long current() {
        Long generation = jdbcTemplate.queryForObject(CURRENT_GENERATION_SQL, Long.class);
        if (generation == null) {
            throw new IllegalStateException("No se encontró la generación del catálogo.");
        }
        return generation;
    }
}
