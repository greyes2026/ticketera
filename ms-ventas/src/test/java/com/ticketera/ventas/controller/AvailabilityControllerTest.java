package com.ticketera.ventas.controller;

import com.ticketera.ventas.dto.ErrorResponse;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import com.ticketera.ventas.service.AvailabilityService;
import com.ticketera.ventas.service.EventExistenceVerificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AvailabilityControllerTest {

    @Mock
    private InventoryConfigurationRepository inventoryConfigurationRepository;
    @Mock
    private EventExistenceVerificationService eventExistenceVerificationService;

    private AvailabilityController controller;

    @BeforeEach
    void setUp() {
        controller = new AvailabilityController(new AvailabilityService(
                inventoryConfigurationRepository, eventExistenceVerificationService));
        when(inventoryConfigurationRepository.findMaxConfigurationVersionByEventId("evt-001"))
                .thenReturn(Optional.empty());
    }

    @Test
    void inexistenciaConfirmadaSigueRespondiendo404() {
        when(eventExistenceVerificationService.verifyEventExists("evt-001"))
                .thenReturn(new EventExistenceVerificationService.EventExistence(false, null));

        ResponseEntity<?> response = controller.getAvailability("evt-001", "corr-1");

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals("EVENT_NOT_FOUND", ((ErrorResponse) response.getBody()).getCode());
    }

    @Test
    void eventoExistenteSinInventarioSigueRespondiendo409() {
        when(eventExistenceVerificationService.verifyEventExists("evt-001"))
                .thenReturn(new EventExistenceVerificationService.EventExistence(
                        true, java.util.Map.of("eventId", "evt-001", "exists", true)));

        ResponseEntity<?> response = controller.getAvailability("evt-001", "corr-1");

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("INVENTORY_NOT_INITIALIZED", ((ErrorResponse) response.getBody()).getCode());
    }

    @Test
    void falloTecnicoDeVerificacionSigueRespondiendo503() {
        when(eventExistenceVerificationService.verifyEventExists("evt-001"))
                .thenThrow(new EventExistenceVerificationService.EventExistenceVerificationException(
                        "SERVICE_UNAVAILABLE", "No se pudo verificar la existencia del evento."));

        ResponseEntity<?> response = controller.getAvailability("evt-001", "corr-1");

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("SERVICE_UNAVAILABLE", ((ErrorResponse) response.getBody()).getCode());
    }
}
