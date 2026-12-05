package com.ticketera.ventas.service;

import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.domain.InventoryZone;
import com.ticketera.ventas.domain.NumberedSeat;
import com.ticketera.ventas.dto.AvailabilityResponse;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class AvailabilityService {

    private final InventoryConfigurationRepository inventoryConfigurationRepository;
    private final EventExistenceVerificationService eventExistenceVerificationService;

    public AvailabilityService(
            InventoryConfigurationRepository inventoryConfigurationRepository,
            EventExistenceVerificationService eventExistenceVerificationService) {
        this.inventoryConfigurationRepository = inventoryConfigurationRepository;
        this.eventExistenceVerificationService = eventExistenceVerificationService;
    }

    public AvailabilityResponse getAvailability(String eventId) {
        // Find the operative inventory configuration (latest version)
        Optional<Integer> maxVersionOpt = inventoryConfigurationRepository.findMaxConfigurationVersionByEventId(eventId);

        if (maxVersionOpt.isEmpty()) {
            // No inventory configuration exists
            // Need to verify if event exists
            EventExistenceVerificationService.EventExistence existence = eventExistenceVerificationService.verifyEventExists(eventId);
            if (existence.exists()) {
                // Event exists but no inventory
                throw new AvailabilityException("INVENTORY_NOT_INITIALIZED", "El evento existe, pero su inventario todavía no está inicializado.");
            } else {
                // Event doesn't exist
                throw new AvailabilityException("EVENT_NOT_FOUND", "Evento no encontrado.");
            }
        }

        Integer maxVersion = maxVersionOpt.get();
        Optional<InventoryConfiguration> configOpt = inventoryConfigurationRepository.findByEventIdAndConfigurationVersion(eventId, maxVersion);

        if (configOpt.isEmpty()) {
            throw new AvailabilityException("INVENTORY_NOT_INITIALIZED", "El evento existe, pero su inventario todavía no está inicializado.");
        }

        InventoryConfiguration config = configOpt.get();

        // Check if event has started: now >= startsAt
        // For this check, we need to verify with the Events service
        // The event start time is stored in ms-eventos, not in ms-ventas
        // Therefore, we need to call an endpoint to get the event details
        boolean eventAlreadyStarted = eventExistenceVerificationService.hasEventStarted(eventId);
        if (eventAlreadyStarted) {
            throw new AvailabilityException("EVENT_ALREADY_STARTED", "Existe una versión de inventario operativa y now >= startsAt, incluido el instante de inicio.");
        }

        // Build response
        List<AvailabilityResponse.SeatInfo> seats = new ArrayList<>();
        List<AvailabilityResponse.ZoneInfo> zones = new ArrayList<>();

        for (InventoryZone zone : config.getZones()) {
            if ("NUMBERED".equals(zone.getZoneType())) {
                // Add available numbered seats
                for (NumberedSeat seat : zone.getSeats()) {
                    if (seat.getAvailable()) {
                        seats.add(new AvailabilityResponse.SeatInfo(
                                zone.getZoneId(),
                                seat.getSeatNumber(),
                                zone.getPriceARS()
                        ));
                    }
                }
            } else if ("NON_NUMBERED".equals(zone.getZoneType())) {
                // Add zone with available quantity
                zones.add(new AvailabilityResponse.ZoneInfo(
                        zone.getZoneId(),
                        zone.getAvailableCapacity() != null ? zone.getAvailableCapacity() : 0,
                        zone.getPriceARS()
                ));
            }
        }

        return new AvailabilityResponse(eventId, maxVersion, seats, zones);
    }

    public static class AvailabilityException extends RuntimeException {
        private final String code;

        public AvailabilityException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String getCode() {
            return code;
        }
    }
}
