package com.ticketera.ventas.service;

import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.dto.EventPublished;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventPublishedServiceTest {

    @Mock
    private InventoryConfigurationRepository inventoryConfigRepository;

    @InjectMocks
    private EventPublishedService service;

    private String eventId;
    private Integer configurationVersion;
    private EventPublished eventPublished;
    private InventoryConfiguration inventory;

    @BeforeEach
    void setUp() {
        eventId = "evt-test-001";
        configurationVersion = 1;

        eventPublished = new EventPublished();
        eventPublished.setEventId(eventId);
        eventPublished.setConfigurationVersion(configurationVersion);

        inventory = new InventoryConfiguration();
        inventory.setEventId(eventId);
        inventory.setConfigurationVersion(configurationVersion);
        inventory.setSalesEnabled(false);
        inventory.setClosed(false);
    }

    @Test
    void enablesSalesForCurrentOpenConfiguration() {
        when(inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(eventId, configurationVersion))
                .thenReturn(Optional.of(inventory));
        when(inventoryConfigRepository.findMaxConfigurationVersionByEventId(eventId))
                .thenReturn(Optional.of(configurationVersion));

        service.process(eventPublished);

        org.junit.jupiter.api.Assertions.assertEquals(true, inventory.getSalesEnabled());
        verify(inventoryConfigRepository).save(inventory);
    }

    @Test
    void doesNotModifyConfigurationWhenSalesAreAlreadyEnabled() {
        inventory.setSalesEnabled(true);

        when(inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(eventId, configurationVersion))
                .thenReturn(Optional.of(inventory));
        when(inventoryConfigRepository.findMaxConfigurationVersionByEventId(eventId))
                .thenReturn(Optional.of(configurationVersion));

        service.process(eventPublished);

        verify(inventoryConfigRepository, never()).save(any());
    }

    @Test
    void ignoresObsoleteConfigurationVersion() {
        when(inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(eventId, configurationVersion))
                .thenReturn(Optional.of(inventory));
        when(inventoryConfigRepository.findMaxConfigurationVersionByEventId(eventId))
                .thenReturn(Optional.of(2));

        service.process(eventPublished);

        org.junit.jupiter.api.Assertions.assertEquals(false, inventory.getSalesEnabled());
        verify(inventoryConfigRepository, never()).save(any());
    }

    @Test
    void doesNotReopenClosedConfiguration() {
        inventory.setClosed(true);

        when(inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(eventId, configurationVersion))
                .thenReturn(Optional.of(inventory));
        when(inventoryConfigRepository.findMaxConfigurationVersionByEventId(eventId))
                .thenReturn(Optional.of(configurationVersion));

        service.process(eventPublished);

        org.junit.jupiter.api.Assertions.assertEquals(false, inventory.getSalesEnabled());
        verify(inventoryConfigRepository, never()).save(any());
    }

    @Test
    void ignoresMissingConfiguration() {
        when(inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(eventId, configurationVersion))
                .thenReturn(Optional.empty());

        service.process(eventPublished);

        verify(inventoryConfigRepository, never()).save(any());
        verify(inventoryConfigRepository, never()).findMaxConfigurationVersionByEventId(any());
    }

    @Test
    void rejectsMessageWithoutEventId() {
        eventPublished.setEventId(" ");

        assertThrows(IllegalArgumentException.class,
                () -> service.process(eventPublished));

        verifyNoInteractions(inventoryConfigRepository);
    }
}
