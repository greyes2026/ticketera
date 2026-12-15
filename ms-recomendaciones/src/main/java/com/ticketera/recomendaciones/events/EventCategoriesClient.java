package com.ticketera.recomendaciones.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class EventCategoriesClient {
    private static final Logger log = LoggerFactory.getLogger(EventCategoriesClient.class);
    private static final ObjectReader JSON = new ObjectMapper().reader()
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final RestClient client;
    private final String serviceToken;
    private final MeterRegistry registry;

    public EventCategoriesClient(RestClient client, String serviceToken, MeterRegistry registry) {
        if (client == null || serviceToken == null || serviceToken.isBlank()) {
            throw new IllegalArgumentException("El cliente y el token de servicio de Eventos son obligatorios");
        }
        this.client = client;
        this.serviceToken = serviceToken;
        this.registry = registry;
    }

    public CategoryResolution resolve(List<String> eventIds) {
        if (eventIds == null || eventIds.isEmpty() || eventIds.size() > 20
                || eventIds.stream().anyMatch(id -> id == null || id.isEmpty())
                || new HashSet<>(eventIds).size() != eventIds.size()) {
            throw new IllegalArgumentException("El lote de eventos debe contener entre 1 y 20 IDs válidos y únicos");
        }

        String body;
        try {
            body = client.post().uri("/api/v1/internal/events/categories")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Service-Token", serviceToken)
                    .body(Map.of("eventIds", eventIds))
                    .retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (request, result) -> {
                        int status = result.getStatusCode().value();
                        CategoryResolution.Status reason;
                        if (status == 401 || status == 403) {
                            reason = CategoryResolution.Status.AUTH_ERROR;
                        } else if (status >= 400 && status < 500) {
                            reason = CategoryResolution.Status.CLIENT_ERROR;
                        } else if (status >= 500 && status < 600) {
                            reason = CategoryResolution.Status.SERVER_ERROR;
                        } else {
                            reason = CategoryResolution.Status.HTTP_ERROR;
                        }
                        if (reason != CategoryResolution.Status.HTTP_ERROR) {
                            registry.counter("recommendations.events.categories.http.errors",
                                    "type", reason.name()).increment();
                        }
                        log.warn("Error HTTP {} en batch de categorías: {}", status, reason);
                        throw new BatchHttpException(reason);
                    })
                    .body(String.class);
        } catch (BatchHttpException e) {
            return failure(e.reason);
        } catch (ResourceAccessException e) {
            log.warn("Error de conexión o timeout en batch de categorías");
            return failure(CategoryResolution.Status.CONNECTION_ERROR);
        } catch (RestClientException e) {
            Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
            if (cause instanceof SocketException || cause instanceof SocketTimeoutException) {
                log.warn("Error de conexión o timeout en batch de categorías");
                return failure(CategoryResolution.Status.CONNECTION_ERROR);
            }
            log.warn("Respuesta inválida en batch de categorías");
            return failure(CategoryResolution.Status.INVALID_RESPONSE);
        }
        try {
            return validate(body == null ? null : JSON.readTree(body), eventIds);
        } catch (JsonProcessingException e) {
            return invalidResponse();
        }
    }

    private CategoryResolution validate(JsonNode response, List<String> eventIds) {
        JsonNode entries = response == null ? null : response.get("categories");
        if (entries == null || !entries.isArray()) {
            return invalidResponse();
        }
        Set<String> requested = Set.copyOf(eventIds);
        Set<String> seen = new HashSet<>();
        Map<String, String> resolved = new HashMap<>();
        for (JsonNode entry : entries) {
            JsonNode id = entry == null ? null : entry.get("eventId");
            JsonNode category = entry == null ? null : entry.get("categoryId");
            if (id == null || !id.isTextual() || id.textValue().isEmpty()
                    || !requested.contains(id.textValue()) || !seen.add(id.textValue())
                    || category == null || !(category.isNull() || category.isTextual())) {
                return invalidResponse();
            }
            if (category.isTextual() && !category.textValue().isEmpty()) {
                resolved.put(id.textValue(), category.textValue());
            }
        }
        if (resolved.size() != eventIds.size()) {
            return failure(CategoryResolution.Status.INCOMPLETE);
        }
        return new CategoryResolution(CategoryResolution.Status.COMPLETE, resolved);
    }

    private CategoryResolution invalidResponse() {
        log.warn("Respuesta inválida en batch de categorías");
        return failure(CategoryResolution.Status.INVALID_RESPONSE);
    }

    private CategoryResolution failure(CategoryResolution.Status status) {
        return new CategoryResolution(status, Map.of());
    }

    private static class BatchHttpException extends RuntimeException {
        private final CategoryResolution.Status reason;

        BatchHttpException(CategoryResolution.Status reason) {
            this.reason = reason;
        }
    }
}
