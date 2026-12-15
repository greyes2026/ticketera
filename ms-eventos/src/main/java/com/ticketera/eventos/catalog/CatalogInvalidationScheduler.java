package com.ticketera.eventos.catalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Scheduler dedicado a la invalidación del catálogo; independiente de la outbox de RabbitMQ. */
@Component
public class CatalogInvalidationScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(CatalogInvalidationScheduler.class);

    private final CatalogInvalidationProcessor processor;

    public CatalogInvalidationScheduler(CatalogInvalidationProcessor processor) {
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${events.catalog-invalidation.poll-interval:1000}")
    public void propagatePendingInvalidations() {
        try {
            processor.processPending();
        } catch (RuntimeException e) {
            // Las notificaciones siguen pendientes en PostgreSQL y se reintentan en el próximo ciclo.
            LOGGER.warn("Falló el ciclo de invalidación del catálogo ({}).", e.getClass().getSimpleName());
        }
    }
}
