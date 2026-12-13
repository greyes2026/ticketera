package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.domain.Outbox;
import com.ticketera.ventas.dto.EventPublished;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import com.ticketera.ventas.persistence.OutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventPublishedServiceTest {

    @Mock
    private InventoryConfigurationRepository inventoryConfigRepository;

    @Mock
    private OutboxRepository outboxRepository;

    private EventPublishedService service;
    private ObjectMapper objectMapper;

    private String eventId;
    private Integer configurationVersion;
    private EventPublished eventPublished;
    private InventoryConfiguration inventory;

    @BeforeEach
    void setUp() {
        eventId = "evt-test-001";
        configurationVersion = 1;

        objectMapper = new ObjectMapper();
        service = new EventPublishedService(
                inventoryConfigRepository,
                outboxRepository,
                objectMapper,
                "sales.activation.result"
        );

        eventPublished = new EventPublished();
        eventPublished.setEventId(eventId);
        eventPublished.setConfigurationVersion(configurationVersion);
        eventPublished.setActivationAttemptId("attempt-001");
        eventPublished.setCorrelationId("correlation-001");
        eventPublished.setActivationRetryNumber(0);

        inventory = new InventoryConfiguration();
        inventory.setEventId(eventId);
        inventory.setConfigurationVersion(configurationVersion);
        inventory.setSalesEnabled(false);
        inventory.setClosed(false);
    }

    private void configureCurrentInventory() {
        when(inventoryConfigRepository.findMaxConfigurationVersionByEventId(eventId))
                .thenReturn(Optional.of(configurationVersion));
        when(inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(eventId, configurationVersion))
                .thenReturn(Optional.of(inventory));
    }

    private JsonNode captureResult() throws Exception {
        ArgumentCaptor<Outbox> captor = ArgumentCaptor.forClass(Outbox.class);
        verify(outboxRepository).save(captor.capture());

        Outbox saved = captor.getValue();
        assertEquals(eventId, saved.getEventId());
        assertEquals("correlation-001", saved.getCorrelationId());
        assertEquals("SalesActivationResult", saved.getMessageType());
        assertEquals("sales.activation.result", saved.getRoutingKey());
        assertFalse(saved.getPublished());

        return objectMapper.readTree(saved.getMessagePayload());
    }

    @Test
    void enablesSalesAndPersistsSuccessResult() throws Exception {
        configureCurrentInventory();

        service.process(eventPublished);

        assertTrue(inventory.getSalesEnabled());
        verify(inventoryConfigRepository).save(inventory);

        JsonNode result = captureResult();
        assertEquals("SUCCESS", result.get("status").asText());
        assertTrue(result.get("reason").isNull());
        assertTrue(result.get("message").isNull());
        assertEquals("attempt-001", result.get("activationAttemptId").asText());
        assertEquals(0, result.get("activationRetryNumber").asInt());
    }

    @Test
    void persistsSuccessWhenSalesAreAlreadyEnabled() throws Exception {
        inventory.setSalesEnabled(true);
        configureCurrentInventory();

        service.process(eventPublished);

        verify(inventoryConfigRepository, never()).save(any());

        JsonNode result = captureResult();
        assertEquals("SUCCESS", result.get("status").asText());
    }

    @Test
    void rejectsObsoleteConfigurationVersion() throws Exception {
        when(inventoryConfigRepository.findMaxConfigurationVersionByEventId(eventId))
                .thenReturn(Optional.of(2));

        service.process(eventPublished);

        assertFalse(inventory.getSalesEnabled());
        verify(inventoryConfigRepository, never())
                .findByEventIdAndConfigurationVersionForUpdate(any(), any());
        verify(inventoryConfigRepository, never()).save(any());

        JsonNode result = captureResult();
        assertEquals("REJECTED", result.get("status").asText());
        assertEquals("OBSOLETE_VERSION", result.get("reason").asText());
    }

    @Test
    void rejectsConfigurationVersionMismatch() throws Exception {
        eventPublished.setConfigurationVersion(3);

        when(inventoryConfigRepository.findMaxConfigurationVersionByEventId(eventId))
                .thenReturn(Optional.of(2));

        service.process(eventPublished);

        verify(inventoryConfigRepository, never()).save(any());

        JsonNode result = captureResult();
        assertEquals("REJECTED", result.get("status").asText());
        assertEquals("CONFIGURATION_VERSION_MISMATCH", result.get("reason").asText());
    }

    @Test
    void rejectsWhenInventoryDoesNotExist() throws Exception {
        when(inventoryConfigRepository.findMaxConfigurationVersionByEventId(eventId))
                .thenReturn(Optional.empty());

        service.process(eventPublished);

        verify(inventoryConfigRepository, never()).save(any());

        JsonNode result = captureResult();
        assertEquals("REJECTED", result.get("status").asText());
        assertEquals("INVENTORY_NOT_FOUND", result.get("reason").asText());
    }

    @Test
    void rejectsClosedInventory() throws Exception {
        inventory.setClosed(true);
        configureCurrentInventory();

        service.process(eventPublished);

        assertFalse(inventory.getSalesEnabled());
        verify(inventoryConfigRepository, never()).save(any());

        JsonNode result = captureResult();
        assertEquals("REJECTED", result.get("status").asText());
        assertEquals("INVENTORY_CLOSED", result.get("reason").asText());
    }

    @Test
    void rejectsMessageWithoutEventId() {
        eventPublished.setEventId(" ");

        assertThrows(IllegalArgumentException.class,
                () -> service.process(eventPublished));

        verifyNoInteractions(inventoryConfigRepository, outboxRepository);
    }

    @Test
    void rejectsMessageWithoutActivationAttemptId() {
        eventPublished.setActivationAttemptId(null);

        assertThrows(IllegalArgumentException.class,
                () -> service.process(eventPublished));

        verifyNoInteractions(inventoryConfigRepository, outboxRepository);
    }
}
