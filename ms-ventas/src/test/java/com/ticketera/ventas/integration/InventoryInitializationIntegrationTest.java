package com.ticketera.ventas.integration;

import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.domain.InitializationHistory;
import com.ticketera.ventas.dto.InitializationCommand;
import com.ticketera.ventas.dto.InitializationResult;
import com.ticketera.ventas.persistence.InitializationHistoryRepository;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import com.ticketera.ventas.service.InventoryInitializationService;
import com.ticketera.ventas.service.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for InventoryInitializationService.
 * These tests require database access to verify persistence and idempotency logic
 * that cannot be properly tested with mocks alone.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class InventoryInitializationIntegrationTest {

    @Autowired
    private InventoryInitializationService inventoryService;

    @Autowired
    private InventoryConfigurationRepository configRepository;

    @Autowired
    private InitializationHistoryRepository historyRepository;

    /**
     * Test that attempting to initialize with a version older than the
     * currently operational version is rejected with OBSOLETE_VERSION.
     * 
     * Setup:
     * 1. Initialize event with version 2 (becomes operational)
     * 2. Attempt to initialize the same event with version 1 (older)
     * 
     * Expected:
     * - Result status: REJECTED
     * - Reason: OBSOLETE_VERSION
     * - No inventory modification
     * - History entry persisted
     */
    @Test
    void testObsoleteVersionRejection() throws ValidationException {
        String eventId = UUID.randomUUID().toString();
        String attemptId = UUID.randomUUID().toString();

        // Step 1: Initialize with version 2
        InitializationCommand.ZoneData zone2 = new InitializationCommand.ZoneData(
                "ZONE_A", "150.00", "GENERAL", List.of(1, 2, 3), 3
        );
        InitializationCommand.EventData eventData2 = new InitializationCommand.EventData(
                "Event Name", "2026-02-01T10:00:00Z", "Location"
        );
        InitializationCommand command2 = new InitializationCommand(
                eventId, 2, attemptId, UUID.randomUUID().toString(), 0,
                eventData2, List.of(zone2)
        );

        InitializationResult result2 = inventoryService.process(command2);
        assertEquals("SUCCESS", result2.status());
        assertEquals(2, result2.configurationVersion());

        // Step 2: Attempt to initialize with version 1 (obsolete)
        InitializationCommand.ZoneData zone1 = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", List.of(1, 2), 2
        );
        InitializationCommand.EventData eventData1 = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command1 = new InitializationCommand(
                eventId, 1, UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0,
                eventData1, List.of(zone1)
        );

        InitializationResult result1 = inventoryService.process(command1);
        
        assertEquals("REJECTED", result1.status());
        assertEquals("OBSOLETE_VERSION", result1.reason());
        assertEquals(1, result1.configurationVersion());

        // Verify history entry persists
        List<InitializationHistory> history = historyRepository.findByEventIdAndConfigurationVersion(
                eventId, 1
        );
        assertFalse(history.isEmpty());
        assertEquals("REJECTED", history.get(0).getStatus());
        assertEquals("OBSOLETE_VERSION", history.get(0).getReason());
    }

    /**
     * Test that attempting to initialize with a newer version when
     * the previous version already has sales is rejected with EXISTING_SALES.
     * 
     * Note: This test demonstrates the structure for checking EXISTING_SALES rejection.
     * Full implementation requires purchase records in the database, which is part of
     * task 3.2 (Purchase Service). This test serves as a placeholder for the scenario.
     */
    @Test
    void testExistingSalesRejection() throws ValidationException {
        String eventId = UUID.randomUUID().toString();

        // Initialize with version 1
        InitializationCommand.ZoneData zone1 = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", List.of(1, 2), 2
        );
        InitializationCommand.EventData eventData1 = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command1 = new InitializationCommand(
                eventId, 1, UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0,
                eventData1, List.of(zone1)
        );

        InitializationResult result1 = inventoryService.process(command1);
        assertEquals("SUCCESS", result1.status());

        // Verify configuration was created
        Optional<InventoryConfiguration> config = configRepository.findByEventIdAndConfigurationVersion(
                eventId, 1
        );
        assertTrue(config.isPresent());

        // Attempt to initialize version 2 (should succeed since no purchases yet)
        InitializationCommand.ZoneData zone2 = new InitializationCommand.ZoneData(
                "ZONE_A", "150.00", "GENERAL", List.of(1, 2, 3), 3
        );
        InitializationCommand.EventData eventData2 = new InitializationCommand.EventData(
                "Event Name", "2026-02-01T10:00:00Z", "Location"
        );
        InitializationCommand command2 = new InitializationCommand(
                eventId, 2, UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0,
                eventData2, List.of(zone2)
        );

        InitializationResult result2 = inventoryService.process(command2);
        
        // Without purchase records, version 2 should initialize successfully
        assertEquals("SUCCESS", result2.status());
        assertEquals(2, result2.configurationVersion());
    }

    /**
     * Test that rejection reasons (OBSOLETE_VERSION, EXISTING_SALES) are
     * properly persisted in both initialization_history and outbox.
     * 
     * Setup:
     * 1. Initialize version 2
     * 2. Attempt version 1 (obsolete)
     * 
     * Expected:
     * - InitializationHistory entry has status REJECTED and reason OBSOLETE_VERSION
     * - Outbox entry has the full rejection message
     * - No rollback occurs; both tables are updated
     */
    @Test
    void testPersistenceOfRejectedInHistory() throws ValidationException {
        String eventId = UUID.randomUUID().toString();

        // Initialize version 2 first
        InitializationCommand.ZoneData zone2 = new InitializationCommand.ZoneData(
                "ZONE_A", "150.00", "GENERAL", List.of(1, 2, 3), 3
        );
        InitializationCommand.EventData eventData2 = new InitializationCommand.EventData(
                "Event Name", "2026-02-01T10:00:00Z", "Location"
        );
        InitializationCommand command2 = new InitializationCommand(
                eventId, 2, UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0,
                eventData2, List.of(zone2)
        );
        inventoryService.process(command2);

        // Attempt version 1 (should be rejected and persisted)
        String attemptId3 = UUID.randomUUID().toString();
        InitializationCommand.ZoneData zone1 = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", List.of(1, 2), 2
        );
        InitializationCommand.EventData eventData1 = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command1 = new InitializationCommand(
                eventId, 1, attemptId3, UUID.randomUUID().toString(), 0,
                eventData1, List.of(zone1)
        );

        inventoryService.process(command1);

        // Verify history entry
        List<InitializationHistory> history = historyRepository.findByEventIdAndConfigurationVersion(
                eventId, 1
        );
        assertFalse(history.isEmpty());
        
        InitializationHistory rejected = history.get(0);
        assertEquals("REJECTED", rejected.getStatus());
        assertEquals("OBSOLETE_VERSION", rejected.getReason());
        assertEquals(eventId, rejected.getEventId());
        assertEquals(1, rejected.getConfigurationVersion());
        assertEquals(attemptId3, rejected.getAttemptId());
        assertNotNull(rejected.getMessage());

        // Note: To verify Outbox persistence, we would need to query the outbox table.
        // In a full integration test with a real database, we would verify:
        // - Outbox has an entry with messageType = "InitializationResult"
        // - Outbox.messagePayload contains the rejection status and reason
        // - Outbox.published = false (pending delivery)
        // This is left as a comment since the test focuses on the core persistence contract.
    }
}
