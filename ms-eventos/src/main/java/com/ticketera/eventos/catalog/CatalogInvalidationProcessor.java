package com.ticketera.eventos.catalog;

import com.ticketera.eventos.catalog.CatalogInvalidationOutboxStore.PendingInvalidation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;

/**
 * Propaga a Redis las notificaciones pendientes, en una transacción propia y separada de las
 * mutaciones. Como la propagación es monótona, basta aplicar la mayor generación del lote.
 * Si Redis falla, las filas quedan pendientes con un nuevo intento programado; si falla el
 * marcado tras propagar, la transacción se revierte y la reentrega es idempotente.
 */
@Component
public class CatalogInvalidationProcessor {

    private static final Logger LOGGER = LoggerFactory.getLogger(CatalogInvalidationProcessor.class);

    private final CatalogInvalidationOutboxStore store;
    private final CatalogCachePropagator propagator;
    private final TransactionTemplate transactionTemplate;
    private final int batchSize;
    private final Duration retryDelay;

    public CatalogInvalidationProcessor(
            CatalogInvalidationOutboxStore store,
            CatalogCachePropagator propagator,
            PlatformTransactionManager transactionManager,
            @Value("${events.catalog-invalidation.batch-size:100}") int batchSize,
            @Value("${events.catalog-invalidation.retry-delay:5s}") Duration retryDelay) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("events.catalog-invalidation.batch-size debe ser positivo.");
        }
        if (retryDelay.isNegative()) {
            throw new IllegalArgumentException("events.catalog-invalidation.retry-delay no puede ser negativo.");
        }
        this.store = store;
        this.propagator = propagator;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
        this.retryDelay = retryDelay;
    }

    /** Procesa un lote y devuelve cuántas notificaciones quedaron propagadas. */
    public int processPending() {
        Integer processed = transactionTemplate.execute(status -> processBatch());
        return processed == null ? 0 : processed;
    }

    private int processBatch() {
        List<PendingInvalidation> pending = store.lockPending(batchSize);
        if (pending.isEmpty()) {
            return 0;
        }
        long target = pending.stream().mapToLong(PendingInvalidation::generation).max().getAsLong();
        List<Long> ids = pending.stream().map(PendingInvalidation::id).toList();

        try {
            propagator.propagate(target);
        } catch (RuntimeException e) {
            // Solo el tipo de error: el mensaje podría incluir datos de conexión.
            String error = e.getClass().getSimpleName();
            store.markFailed(ids, retryDelay, error);
            LOGGER.warn("No se pudo propagar la invalidación del catálogo hasta la generación {} ({}); "
                    + "{} notificación(es) quedan pendientes para reintento.", target, error, ids.size());
            return 0;
        }

        store.markProcessed(ids);
        return ids.size();
    }
}
