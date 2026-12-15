package com.ticketera.recomendaciones.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class EventCatalogClient {
    private static final ObjectReader JSON = new ObjectMapper().reader()
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final RestClient client;
    private final int pageSize;

    public EventCatalogClient(RestClient client, int pageSize) {
        if (pageSize < 1) {
            throw new IllegalArgumentException("recommendations.catalog.page-size debe ser positivo");
        }
        this.client = client;
        this.pageSize = pageSize;
    }

    public List<CatalogEvent> fetchAll() {
        Map<String, CatalogEvent> events = new LinkedHashMap<>();
        int page = 1;
        int totalPages;
        do {
            JsonNode payload = fetchPage(page);
            JsonNode content = payload == null ? null : payload.get("content");
            if (content == null || !content.isArray()
                    || !positiveInt(payload.get("page")) || payload.get("page").intValue() != page
                    || !positiveInt(payload.get("size")) || !nonNegativeLong(payload.get("totalElements"))
                    || !nonNegativeInt(payload.get("totalPages"))) {
                throw invalidResponse();
            }
            totalPages = payload.get("totalPages").intValue();
            for (JsonNode item : content) {
                CatalogEvent event = parseEvent(item);
                events.putIfAbsent(event.eventId(), event);
            }
            if (page >= totalPages) {
                break;
            }
            page++;
        } while (true);
        return List.copyOf(events.values());
    }

    private JsonNode fetchPage(int page) {
        String body;
        try {
            body = client.get()
                    .uri(builder -> builder.path("/api/v1/events")
                            .queryParam("page", page).queryParam("size", pageSize).build())
                    .retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (request, response) -> {
                        HttpStatus mapped = response.getStatusCode().is5xxServerError()
                                ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
                        throw new ResponseStatusException(mapped, "Error HTTP del catálogo de Eventos");
                    })
                    .body(String.class);
        } catch (ResourceAccessException e) {
            throw unavailable();
        } catch (RestClientException e) {
            Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
            if (cause instanceof SocketException || cause instanceof SocketTimeoutException) {
                throw unavailable();
            }
            throw invalidResponse();
        }
        try {
            return body == null ? null : JSON.readTree(body);
        } catch (JsonProcessingException e) {
            throw invalidResponse();
        }
    }

    private CatalogEvent parseEvent(JsonNode item) {
        if (item == null || !item.isObject() || !text(item, "eventId") || item.get("eventId").textValue().isEmpty()
                || !text(item, "name") || !text(item, "description") || !text(item, "type")
                || !text(item, "categoryId") || !text(item, "startsAt") || !text(item, "location")
                || !text(item, "status") || !item.path("participants").isArray()) {
            throw invalidResponse();
        }
        List<String> participants = new ArrayList<>();
        for (JsonNode participant : item.get("participants")) {
            if (!participant.isTextual()) {
                throw invalidResponse();
            }
            participants.add(participant.textValue());
        }
        OffsetDateTime startsAt;
        try {
            startsAt = OffsetDateTime.parse(item.get("startsAt").textValue());
        } catch (DateTimeParseException e) {
            throw invalidResponse();
        }
        return new CatalogEvent(item.get("eventId").textValue(), item.get("name").textValue(),
                item.get("description").textValue(), item.get("type").textValue(),
                item.get("categoryId").textValue(), participants, startsAt,
                item.get("location").textValue(), item.get("status").textValue());
    }

    private boolean text(JsonNode node, String field) {
        return node.has(field) && node.get(field).isTextual();
    }

    private boolean positiveInt(JsonNode value) {
        return nonNegativeInt(value) && value.intValue() > 0;
    }

    private boolean nonNegativeInt(JsonNode value) {
        return value != null && value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0;
    }

    private boolean nonNegativeLong(JsonNode value) {
        return value != null && value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= 0;
    }

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Catálogo de Eventos no disponible");
    }

    private ResponseStatusException invalidResponse() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Respuesta inválida del catálogo de Eventos");
    }
}
