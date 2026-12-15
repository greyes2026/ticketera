package com.ticketera.eventos.catalog;

/** Mutaciones confirmadas que cambian el catálogo público y requieren invalidar la caché. */
public enum CatalogInvalidationReason {
    EVENT_PUBLISHED,
    EVENT_UNPUBLISHED,
    DESCRIPTION_UPDATED
}
