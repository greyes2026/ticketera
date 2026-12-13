package com.ticketera.identidad.audit;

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
 * Ejecuta {@link AuditOutboxRelay} cada {@code audit.relay.interval}, contado desde el fin del ciclo anterior,
 * así que dos ciclos nunca se superponen. Se desactiva con {@code audit.relay.enabled=false}.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "audit.relay", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AuditRelayScheduling implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(AuditRelayScheduling.class);

    private final AuditOutboxRelay relay;
    private final Duration interval;

    public AuditRelayScheduling(AuditOutboxRelay relay, @Value("${audit.relay.interval:5s}") Duration interval) {
        this.relay = relay;
        this.interval = interval;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(this::runCycle, interval, interval));
    }

    private void runCycle() {
        try {
            relay.relayDue();
        } catch (RuntimeException exception) {
            log.error("Auditoría: error inesperado en el ciclo de la outbox (causa={}).",
                    exception.getClass().getSimpleName());
        }
    }
}
