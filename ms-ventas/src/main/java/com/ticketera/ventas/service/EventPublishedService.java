package com.ticketera.ventas.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.domain.Outbox;
import com.ticketera.ventas.dto.EventPublished;
import com.ticketera.ventas.dto.SalesActivationResult;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import com.ticketera.ventas.persistence.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventPublishedService {

    private static final Logger logger = LoggerFactory.getLogger(EventPublishedService.class);

    private static final String MESSAGE_TYPE = "SalesActivationResult";

    private final InventoryConfigurationRepository inventoryConfigRepository;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final String activationResultRoutingKey;

    public EventPublishedService(
            InventoryConfigurationRepository inventoryConfigRepository,
            OutboxRepository outboxRepository,
            ObjectMapper objectMapper,
            @Value("${ventas.amqp.activation-result-routing-key:sales.activation.result}")
            String activationResultRoutingKey) {

        this.inventoryConfigRepository = inventoryConfigRepository;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.activationResultRoutingKey = activationResultRoutingKey;
    }

    @Transactional
    public void process(EventPublished eventPublished) {
        validateMessage(eventPublished);

        String eventId = eventPublished.getEventId();
        Integer configurationVersion = eventPublished.getConfigurationVersion();

        Integer currentMaxVersion = inventoryConfigRepository
                .findMaxConfigurationVersionByEventId(eventId)
                .orElse(null);

        if (currentMaxVersion == null) {
            persistResult(eventPublished, "REJECTED", "INVENTORY_NOT_FOUND",
                    "No existe inventario inicializado para la versión solicitada.");
            return;
        }

        if (!configurationVersion.equals(currentMaxVersion)) {
            if (configurationVersion < currentMaxVersion) {
                persistResult(eventPublished, "REJECTED", "OBSOLETE_VERSION",
                        "Existe una versión posterior vigente.");
            } else {
                persistResult(eventPublished, "REJECTED", "CONFIGURATION_VERSION_MISMATCH",
                        "La versión solicitada no es la versión operativa.");
            }
            return;
        }

        InventoryConfiguration inventory = inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(eventId, configurationVersion)
                .orElse(null);

        if (inventory == null) {
            persistResult(eventPublished, "REJECTED", "OBSOLETE_VERSION",
                    "Existe una versión posterior vigente.");
            return;
        }

        if (inventory == null) {
            if (configurationVersion < currentMaxVersion) {
                persistResult(eventPublished, "REJECTED", "OBSOLETE_VERSION",
                        "Existe una versión posterior vigente.");
            } else {
                persistResult(eventPublished, "REJECTED", "INVENTORY_NOT_FOUND",
                        "No existe inventario inicializado para la versión solicitada.");
            }
            return;
        }

        // Revalidar la versión máxima después de obtener el bloqueo.
        currentMaxVersion = inventoryConfigRepository
                .findMaxConfigurationVersionByEventId(eventId)
                .orElse(null);

        if (currentMaxVersion == null || !configurationVersion.equals(currentMaxVersion)) {
            persistResult(eventPublished, "REJECTED", "OBSOLETE_VERSION",
                    "Existe una versión posterior vigente.");
            return;
        }

        if (Boolean.TRUE.equals(inventory.getClosed())) {
            persistResult(eventPublished, "REJECTED", "INVENTORY_CLOSED",
                    "El inventario de la versión solicitada está cerrado.");
            return;
        }

        if (!Boolean.TRUE.equals(inventory.getSalesEnabled())) {
            inventory.setSalesEnabled(true);
            inventoryConfigRepository.save(inventory);

            logger.info("Sales enabled: eventId={}, version={}", eventId, configurationVersion);
        } else {
            logger.debug("Sales already enabled: eventId={}, version={}", eventId, configurationVersion);
        }

        persistResult(eventPublished, "SUCCESS", null, null);
    }

    private void validateMessage(EventPublished eventPublished) {
        if (eventPublished == null
                || eventPublished.getEventId() == null
                || eventPublished.getEventId().isBlank()
                || eventPublished.getConfigurationVersion() == null
                || eventPublished.getConfigurationVersion() <= 0
                || eventPublished.getActivationAttemptId() == null
                || eventPublished.getActivationAttemptId().isBlank()
                || eventPublished.getCorrelationId() == null
                || eventPublished.getCorrelationId().isBlank()
                || eventPublished.getActivationRetryNumber() == null
                || eventPublished.getActivationRetryNumber() < 0) {

            throw new IllegalArgumentException("Invalid event.published message");
        }
    }

    private void persistResult(
            EventPublished eventPublished,
            String status,
            String reason,
            String message) {

        SalesActivationResult result = new SalesActivationResult(
                eventPublished.getEventId(),
                eventPublished.getConfigurationVersion(),
                eventPublished.getActivationAttemptId(),
                eventPublished.getCorrelationId(),
                eventPublished.getActivationRetryNumber(),
                status,
                reason,
                message
        );

        try {
            Outbox outboxEntry = new Outbox();
            outboxEntry.setEventId(eventPublished.getEventId());
            outboxEntry.setCorrelationId(eventPublished.getCorrelationId());
            outboxEntry.setMessageType(MESSAGE_TYPE);
            outboxEntry.setRoutingKey(activationResultRoutingKey);
            outboxEntry.setMessagePayload(objectMapper.writeValueAsString(result));
            outboxEntry.setPublished(false);

            outboxRepository.save(outboxEntry);

        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize sales activation result", e);
        }
    }
}
