package com.ticketera.eventos.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.dto.ErrorResponse;
import com.ticketera.eventos.persistence.EventRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/internal/events")
public class InternalEventController {

    private final EventRepository eventRepository;
    private final String expectedServiceToken;
    private final ObjectMapper objectMapper;

    public InternalEventController(
            EventRepository eventRepository,
            @Value("${service.token:}") String expectedServiceToken,
            ObjectMapper objectMapper) {
        this.eventRepository = eventRepository;
        this.expectedServiceToken = expectedServiceToken;
        this.objectMapper = objectMapper;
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

    @PostMapping(value = "/categories", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> categories(
            @RequestBody(required = false) String body,
            @RequestHeader(value = "X-Service-Token", required = false) String serviceToken) {
        String correlationId = UUID.randomUUID().toString();
        if (!isValidServiceToken(serviceToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new ErrorResponse("UNAUTHORIZED", "Credencial de servicio inválida o ausente.", correlationId));
        }

        JsonNode request;
        try {
            request = body == null ? null : objectMapper.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(body);
        } catch (JsonProcessingException e) {
            return invalidCategoriesRequest(correlationId);
        }
        JsonNode eventIds = request == null ? null : request.get("eventIds");
        if (eventIds == null || !eventIds.isArray() || eventIds.isEmpty() || eventIds.size() > 20) {
            return invalidCategoriesRequest(correlationId);
        }

        List<String> ids = new ArrayList<>();
        Set<String> uniqueIds = new HashSet<>();
        for (JsonNode eventId : eventIds) {
            if (!eventId.isTextual() || eventId.textValue().isEmpty() || !uniqueIds.add(eventId.textValue())) {
                return invalidCategoriesRequest(correlationId);
            }
            ids.add(eventId.textValue());
        }

        List<Category> categories = eventRepository.findByEventIdIn(ids).stream()
                .filter(event -> event.getCategoryId() != null && !event.getCategoryId().isEmpty())
                .map(event -> new Category(event.getEventId(), event.getCategoryId()))
                .toList();
        return ResponseEntity.ok(Map.of("categories", categories));
    }

    private ResponseEntity<ErrorResponse> invalidCategoriesRequest(String correlationId) {
        return ResponseEntity.badRequest()
                .body(new ErrorResponse("INVALID_REQUEST", "Solicitud inválida.", correlationId));
    }

    private record Category(String eventId, String categoryId) {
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
