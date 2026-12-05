package com.ticketera.bitacora.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import java.time.Duration;

/**
 * Ejecuta {@link IncompleteRequestReporter} cada {@code audit.incomplete.check-interval}, contado desde el fin de
 * la revisión anterior. Se desactiva con {@code audit.incomplete.enabled=false}; la identificación sigue
 * disponible con {@link IncompleteRequestFinder}.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "audit.incomplete", name = "enabled", havingValue = "true", matchIfMissing = true)
public class IncompleteRequestScheduling implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(IncompleteRequestScheduling.class);

    private final IncompleteRequestReporter reporter;
    private final Duration interval;

    public IncompleteRequestScheduling(IncompleteRequestReporter reporter,
                                       @Value("${audit.incomplete.check-interval:1m}") Duration interval) {
        if (interval == null || interval.isZero() || interval.isNegative()) {
            throw new IllegalStateException("audit.incomplete.check-interval debe ser una duración positiva.");
        }
        this.reporter = reporter;
        this.interval = interval;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(this::runCheck, interval, interval));
    }

    private void runCheck() {
        try {
            reporter.report();
        } catch (RuntimeException exception) {
            log.warn("Auditoría: no se pudieron revisar las solicitudes incompletas (causa={}); se reintenta en {}.",
                    exception.getClass().getSimpleName(), interval);
        }
    }
}
