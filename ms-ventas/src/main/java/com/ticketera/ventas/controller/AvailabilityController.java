package com.ticketera.ventas.controller;

import com.ticketera.ventas.dto.AvailabilityResponse;
import com.ticketera.ventas.dto.ErrorResponse;
import com.ticketera.ventas.service.AvailabilityService;
import com.ticketera.ventas.service.EventExistenceVerificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events")
public class AvailabilityController {

    private static final Logger logger = LoggerFactory.getLogger(AvailabilityController.class);

    private final AvailabilityService availabilityService;

    public AvailabilityController(AvailabilityService availabilityService) {
        this.availabilityService = availabilityService;
    }

    @GetMapping("/{eventId}/availability")
    public ResponseEntity<?> getAvailability(
            @PathVariable String eventId,
            @RequestHeader(value = "X-Correlation-ID", required = false) String correlationId) {

        if (correlationId == null) {
            correlationId = UUID.randomUUID().toString();
        }

        try {
            AvailabilityResponse response = availabilityService.getAvailability(eventId);
            return ResponseEntity.ok(response);
        } catch (AvailabilityService.AvailabilityException e) {
            logger.warn("Availability check failed for eventId: {}, code: {}", eventId, e.getCode());
            
            HttpStatus status;
            switch (e.getCode()) {
                case "EVENT_NOT_FOUND":
                    status = HttpStatus.NOT_FOUND;
                    break;
                case "INVENTORY_NOT_INITIALIZED":
                case "EVENT_ALREADY_STARTED":
                    status = HttpStatus.CONFLICT;
                    break;
                case "SERVICE_UNAVAILABLE":
                    status = HttpStatus.SERVICE_UNAVAILABLE;
                    break;
                default:
                    status = HttpStatus.INTERNAL_SERVER_ERROR;
            }
            
            ErrorResponse errorResponse = new ErrorResponse(e.getCode(), e.getMessage(), correlationId);
            return ResponseEntity.status(status).body(errorResponse);
        } catch (EventExistenceVerificationService.EventExistenceVerificationException e) {
            logger.warn("Service unavailable for eventId: {}", eventId);
            ErrorResponse errorResponse = new ErrorResponse("SERVICE_UNAVAILABLE", e.getMessage(), correlationId);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(errorResponse);
        } catch (Exception e) {
            logger.error("Unexpected error in availability check for eventId: {}", eventId, e);
            ErrorResponse errorResponse = new ErrorResponse("INTERNAL_ERROR", "Error interno.", correlationId);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorResponse);
        }
    }
}
