package com.ticketera.eventos.web;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.ticketera.eventos.dto.ErrorResponse;
import com.ticketera.eventos.dto.EventCategoriesResponse;
import com.ticketera.eventos.dto.EventCategory;
import com.ticketera.eventos.exception.InvalidRequestException;
import com.ticketera.eventos.persistence.EventRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/internal/events")
public class InternalEventController {

    private static final int MAX_EVENT_IDS = 20;

    private final EventRepository eventRepository;
    private final ObjectReader jsonReader;
    private final String expectedServiceToken;

    public InternalEventController(
            EventRepository eventRepository,
            ObjectMapper objectMapper,
            @Value("${service.token:}") String expectedServiceToken) {
        this.eventRepository = eventRepository;
        this.jsonReader = objectMapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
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

    // Content-Type y cuerpo se evalúan aquí, sin "consumes" ni @RequestBody, para que el 401 preceda al 415 y al 400.
    @PostMapping("/categories")
    public ResponseEntity<?> findEventCategories(
            @RequestHeader(value = "X-Service-Token", required = false) String serviceToken,
            HttpServletRequest request) {
        String correlationId = UUID.randomUUID().toString();

        if (!isValidServiceToken(serviceToken)) {
            return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                    "Credencial de servicio inválida o ausente.", correlationId);
        }
        if (!isJson(request.getContentType())) {
            return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                    "El Content-Type debe ser application/json.", correlationId);
        }

        try {
            Set<String> eventIds = parseEventIds(jsonReader.readTree(request.getInputStream()));
            List<EventCategory> categories = eventRepository.findCategoriesByEventIds(eventIds).stream()
                    .filter(category -> category.categoryId() != null && !category.categoryId().isBlank())
                    .toList();
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new EventCategoriesResponse(categories));
        } catch (IOException | InvalidRequestException e) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Solicitud inválida.", correlationId);
        } catch (RuntimeException e) {
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Error interno.", correlationId);
        }
    }

    private static Set<String> parseEventIds(JsonNode body) {
        JsonNode values = body.get("eventIds");
        if (values == null || !values.isArray() || values.isEmpty() || values.size() > MAX_EVENT_IDS) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        Set<String> eventIds = new LinkedHashSet<>();
        for (JsonNode value : values) {
            if (!value.isTextual() || value.textValue().isBlank() || !eventIds.add(value.textValue())) {
                throw new InvalidRequestException("Solicitud inválida.");
            }
        }
        return eventIds;
    }

    private static boolean isJson(String contentType) {
        try {
            return contentType != null
                    && MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
        } catch (InvalidMediaTypeException e) {
            return false;
        }
    }

    private static ResponseEntity<ErrorResponse> error(
            HttpStatus status, String code, String message, String correlationId) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorResponse(code, message, correlationId));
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
