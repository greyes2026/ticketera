package com.ticketera.eventos.web;

import com.ticketera.eventos.dto.ErrorResponse;
import com.ticketera.eventos.persistence.EventRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/internal/events")
public class InternalEventController {

    private final EventRepository eventRepository;
    private final String expectedServiceToken;

    public InternalEventController(
            EventRepository eventRepository,
            @Value("${service.token:}") String expectedServiceToken) {
        this.eventRepository = eventRepository;
        this.expectedServiceToken = expectedServiceToken;
    }

    @GetMapping("/{eventId}/existence")
    public ResponseEntity<?> checkEventExistence(
            @PathVariable String eventId,
            @RequestHeader(value = "X-Service-Token", required = false) String serviceToken) {
        String correlationId = UUID.randomUUID().toString();

        if (!isValidServiceToken(serviceToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorResponse("UNAUTHORIZED", "Credencial de servicio inválida o ausente.", correlationId));
        }

        boolean exists = eventRepository.findByEventId(eventId).isPresent();
        if (!exists) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorResponse("EVENT_NOT_FOUND", "Evento no encontrado.", correlationId));
        }

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("eventId", eventId, "exists", true));
    }

    private boolean isValidServiceToken(String providedToken) {
        if (expectedServiceToken == null || expectedServiceToken.isBlank()) {
            return false;
        }
        if (providedToken == null || providedToken.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                expectedServiceToken.getBytes(StandardCharsets.UTF_8),
                providedToken.getBytes(StandardCharsets.UTF_8)
        );
    }
}
