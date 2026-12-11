package com.ticketera.ventas.service;

import com.ticketera.ventas.dto.InitializationCommand;
import com.ticketera.ventas.dto.InitializationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for InventoryInitializationService.
 * 
 * This class tests the orchestration logic and error handling of InventoryInitializationService,
 * which delegates all transactional work to InventoryTransactionHelper.
 * Complex scenarios requiring database state are tested in InventoryInitializationIntegrationTest.java.
 * 
 * Tests covered here:
 * - Successful initialization (via successful helper call)
 * - Validation error rejection
 * - Technical error persistence in separate transaction
 * - Error handling and ACK behavior in listener
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InventoryInitializationServiceTest {

    @Mock
    private InventoryTransactionHelper transactionHelper;

    @InjectMocks
    private InventoryInitializationService service;

    private String eventId;
    private Integer configVersion;
    private String attemptId;
    private String correlationId;
    private Integer retryNumber;

    @BeforeEach
    void setUp() {
        eventId = UUID.randomUUID().toString();
        configVersion = 1;
        attemptId = UUID.randomUUID().toString();
        correlationId = UUID.randomUUID().toString();
        retryNumber = 0;
    }

    @Test
    void testSuccessfulInitialization() throws ValidationException {
        InitializationCommand.ZoneData zone = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", java.util.Collections.emptyList(), 50
        );
        InitializationCommand.EventData eventData = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command = new InitializationCommand(
                eventId,
                configVersion,
                attemptId,
                correlationId,
                retryNumber,
                eventData,
                java.util.List.of(zone)
        );

        InitializationResult expectedResult = new InitializationResult(
                eventId, configVersion, attemptId, correlationId, retryNumber,
                "SUCCESS", null, null
        );

        when(transactionHelper.performInitialization(command))
                .thenReturn(expectedResult);

        InitializationResult result = service.process(command);

        assertEquals("SUCCESS", result.status());
        assertNull(result.reason());
        assertNull(result.message());
        verify(transactionHelper, times(1)).performInitialization(command);
        verify(transactionHelper, never()).persistTechnicalError(any(), any());
    }

    @Test
    void testValidationErrorRejection() throws ValidationException {
        InitializationCommand.EventData eventData = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command = new InitializationCommand(
                eventId,
                configVersion,
                attemptId,
                correlationId,
                retryNumber,
                eventData,
                java.util.Collections.emptyList()
        );

        when(transactionHelper.performInitialization(command))
                .thenThrow(new ValidationException("Lista de zonas vacía"));
        when(transactionHelper.persistRejection(command, "INVALID_CONFIGURATION", "Lista de zonas vacía"))
                .thenReturn(new InitializationResult(eventId, configVersion, attemptId, correlationId,
                        retryNumber, "REJECTED", "INVALID_CONFIGURATION", "Lista de zonas vacía"));

        InitializationResult result = service.process(command);

        assertEquals("REJECTED", result.status());
        assertEquals("INVALID_CONFIGURATION", result.reason());
        verify(transactionHelper).persistRejection(command, "INVALID_CONFIGURATION", "Lista de zonas vacía");
        verify(transactionHelper, never()).persistTechnicalError(any(), any());
    }

    @Test
    void testTechnicalErrorPersistence() throws ValidationException {
        InitializationCommand.ZoneData zone = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", java.util.Collections.emptyList(), 50
        );
        InitializationCommand.EventData eventData = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command = new InitializationCommand(
                eventId,
                configVersion,
                attemptId,
                correlationId,
                retryNumber,
                eventData,
                java.util.List.of(zone)
        );

        when(transactionHelper.performInitialization(command))
                .thenThrow(new RuntimeException("Database connection lost"));

        InitializationResult errorResult = new InitializationResult(
                eventId, configVersion, attemptId, correlationId, retryNumber,
                "TECHNICAL_ERROR", "PROCESSING_ERROR", "Database connection lost"
        );
        when(transactionHelper.persistTechnicalError(command, "Database connection lost"))
                .thenReturn(errorResult);

        InitializationResult result = service.process(command);

        assertEquals("TECHNICAL_ERROR", result.status());
        assertEquals("PROCESSING_ERROR", result.reason());
        verify(transactionHelper, times(1)).performInitialization(command);
        verify(transactionHelper, times(1)).persistTechnicalError(command, "Database connection lost");
    }

    @Test
    void testExistingSalesRejection() throws ValidationException {
        InitializationCommand.ZoneData zone = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", java.util.Collections.emptyList(), 50
        );
        InitializationCommand.EventData eventData = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command = new InitializationCommand(
                eventId,
                2,
                attemptId,
                correlationId,
                retryNumber,
                eventData,
                java.util.List.of(zone)
        );

        when(transactionHelper.performInitialization(command))
                .thenThrow(new ValidationException("No se puede cambiar la configuración. Existen ventas de la versión anterior."));
        when(transactionHelper.persistRejection(command, "INVALID_CONFIGURATION", "No se puede cambiar la configuración. Existen ventas de la versión anterior."))
                .thenReturn(new InitializationResult(eventId, 2, attemptId, correlationId,
                        retryNumber, "REJECTED", "INVALID_CONFIGURATION", "No se puede cambiar la configuración. Existen ventas de la versión anterior."));

        InitializationResult result = service.process(command);

        assertEquals("REJECTED", result.status());
        assertEquals("INVALID_CONFIGURATION", result.reason());
        verify(transactionHelper).persistRejection(command, "INVALID_CONFIGURATION", "No se puede cambiar la configuración. Existen ventas de la versión anterior.");
    }

    @Test
    void testPersistRejectionFailurePropagates() throws ValidationException {
        InitializationCommand command = new InitializationCommand(eventId, configVersion, attemptId,
                correlationId, retryNumber,
                new InitializationCommand.EventData("Event Name", "2026-01-01T10:00:00Z", "Location"),
                java.util.Collections.emptyList());
        when(transactionHelper.performInitialization(command))
                .thenThrow(new ValidationException("Lista de zonas vacía"));
        when(transactionHelper.persistRejection(any(), any(), any()))
                .thenThrow(new RuntimeException("outbox down"));

        assertThrows(RuntimeException.class, () -> service.process(command));
    }

    @Test
    void testPersistTechnicalErrorFailurePropagates() throws ValidationException {
        InitializationCommand.ZoneData zone = new InitializationCommand.ZoneData(
                "ZONE_A", "100.00", "GENERAL", java.util.Collections.emptyList(), 50
        );
        InitializationCommand.EventData eventData = new InitializationCommand.EventData(
                "Event Name", "2026-01-01T10:00:00Z", "Location"
        );
        InitializationCommand command = new InitializationCommand(
                eventId,
                configVersion,
                attemptId,
                correlationId,
                retryNumber,
                eventData,
                java.util.List.of(zone)
        );

        when(transactionHelper.performInitialization(command))
                .thenThrow(new RuntimeException("Database connection lost"));

        when(transactionHelper.persistTechnicalError(command, "Database connection lost"))
                .thenThrow(new RuntimeException("Failed to persist technical error result"));

        assertThrows(RuntimeException.class, () -> service.process(command));
        
        verify(transactionHelper, times(1)).performInitialization(command);
        verify(transactionHelper, times(1)).persistTechnicalError(command, "Database connection lost");
    }
}
