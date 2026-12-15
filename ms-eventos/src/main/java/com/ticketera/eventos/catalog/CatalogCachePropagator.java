package com.ticketera.eventos.catalog;

/** Propaga a la caché una generación ya confirmada en PostgreSQL. */
public interface CatalogCachePropagator {

    /**
     * Debe ser idempotente y monótona: una generación repetida o anterior a la ya propagada
     * no hace retroceder la marca. Devuelve la generación efectiva tras aplicar el cambio.
     */
    long propagate(long generation);
}
