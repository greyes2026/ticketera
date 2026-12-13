package com.ticketera.ventas.service;

import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.dto.AvailabilityResponse;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AvailabilityServiceTest {

    private static final String EVENT_ID = "evt-001";

    @Mock
    private InventoryConfigurationRepository inventoryConfigurationRepository;
    @Mock
    private EventExistenceVerificationService eventExistenceVerificationService;

    private AvailabilityService availabilityService;

    @BeforeEach
    void setUp() {
        availabilityService = new AvailabilityService(
                inventoryConfigurationRepository, eventExistenceVerificationService);
        when(inventoryConfigurationRepository.findMaxConfigurationVersionByEventId(EVENT_ID))
                .thenReturn(Optional.of(1));
    }

    @Test
    void inicioFuturoDevuelveDisponibilidadSinConsultarEventos() {
        stubConfig(OffsetDateTime.now().plusHours(1));

        AvailabilityResponse response = availabilityService.getAvailability(EVENT_ID);

        assertEquals(EVENT_ID, response.getEventId());
        verifyNoInteractions(eventExistenceVerificationService);
    }

    @Test
    void inicioPasadoRespondeEventAlreadyStarted() {
        stubConfig(OffsetDateTime.now().minusHours(1));

        AvailabilityService.AvailabilityException exception = assertThrows(
                AvailabilityService.AvailabilityException.class,
                () -> availabilityService.getAvailability(EVENT_ID));

        assertEquals("EVENT_ALREADY_STARTED", exception.getCode());
        verifyNoInteractions(eventExistenceVerificationService);
    }

    @Test
    void inicioNuloRespondeServiceUnavailable() {
        stubConfig(null);

        AvailabilityService.AvailabilityException exception = assertThrows(
                AvailabilityService.AvailabilityException.class,
                () -> availabilityService.getAvailability(EVENT_ID));

        assertEquals("SERVICE_UNAVAILABLE", exception.getCode());
        verifyNoInteractions(eventExistenceVerificationService);
    }

    private void stubConfig(OffsetDateTime startsAt) {
        InventoryConfiguration config = new InventoryConfiguration();
        config.setStartsAt(startsAt);
        when(inventoryConfigurationRepository.findByEventIdAndConfigurationVersion(EVENT_ID, 1))
                .thenReturn(Optional.of(config));
    }
}
