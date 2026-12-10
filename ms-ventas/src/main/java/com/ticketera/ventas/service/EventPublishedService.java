package com.ticketera.ventas.service;

import com.ticketera.ventas.dto.EventPublished;
import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventPublishedService {

    private static final Logger logger = LoggerFactory.getLogger(EventPublishedService.class);

    private final InventoryConfigurationRepository inventoryConfigRepository;

    public EventPublishedService(InventoryConfigurationRepository inventoryConfigRepository) {
        this.inventoryConfigRepository = inventoryConfigRepository;
    }

    @Transactional
    public void process(EventPublished eventPublished) {
        String eventId = eventPublished.getEventId();
        Integer configurationVersion = eventPublished.getConfigurationVersion();

        if (eventId == null || eventId.isBlank() || configurationVersion == null) {
            throw new IllegalArgumentException("Invalid event.published message");
        }

        InventoryConfiguration inventory = inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(eventId, configurationVersion)
                .orElse(null);

        if (inventory == null) {
            logger.warn("Published event has no matching inventory configuration: eventId={}, version={}",
                    eventId, configurationVersion);
            return;
        }

        Integer currentMaxVersion = inventoryConfigRepository
                .findMaxConfigurationVersionByEventId(eventId)
                .orElse(null);

        if (!configurationVersion.equals(currentMaxVersion)) {
            logger.info("Ignoring obsolete event.published notification: eventId={}, version={}, currentVersion={}",
                    eventId, configurationVersion, currentMaxVersion);
            return;
        }

        if (Boolean.TRUE.equals(inventory.getClosed())) {
            logger.info("Ignoring event.published notification for closed sales: eventId={}, version={}",
                    eventId, configurationVersion);
            return;
        }

        if (Boolean.TRUE.equals(inventory.getSalesEnabled())) {
            logger.debug("Sales already enabled: eventId={}, version={}", eventId, configurationVersion);
            return;
        }

        inventory.setSalesEnabled(true);
        inventoryConfigRepository.save(inventory);

        logger.info("Sales enabled: eventId={}, version={}", eventId, configurationVersion);
    }
}
