package com.ticketera.ventas.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class SalesInitializationRunner implements ApplicationRunner {

    private static final Logger logger =
            LoggerFactory.getLogger(SalesInitializationRunner.class);

    private final IdempotencyService idempotencyService;
    private final SalesInitializationState initializationState;

    public SalesInitializationRunner(
            IdempotencyService idempotencyService,
            SalesInitializationState initializationState) {
        this.idempotencyService = idempotencyService;
        this.initializationState = initializationState;
    }

    @Override
    public void run(ApplicationArguments args) {
        int recovered = idempotencyService.recoverAbandonedReservations();

        logger.info(
                "Recuperación de idempotencia completada: {} reservas PROCESSING eliminadas.",
                recovered
        );

        initializationState.markReady();
    }
}
