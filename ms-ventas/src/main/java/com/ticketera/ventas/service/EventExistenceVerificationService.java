package com.ticketera.ventas.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.Map;

@Service
public class EventExistenceVerificationService {

    private static final Logger logger = LoggerFactory.getLogger(EventExistenceVerificationService.class);
    private static final long TIMEOUT_MILLIS = 2000;

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String serviceToken;
    private final String eventsBaseUrl;

    public EventExistenceVerificationService(
            RestTemplateBuilder restTemplateBuilder,
            ObjectMapper objectMapper,
            @Value("${service.token:}") String serviceToken,
            @Value("${ms.eventos.url:http://localhost:8082}") String eventsBaseUrl) {
        this.restTemplate = restTemplateBuilder
                .setConnectTimeout(Duration.ofMillis(TIMEOUT_MILLIS))
                .setReadTimeout(Duration.ofMillis(TIMEOUT_MILLIS))
                .build();
        this.objectMapper = objectMapper;
        this.serviceToken = serviceToken;
        this.eventsBaseUrl = eventsBaseUrl;
    }

    public EventExistence verifyEventExists(String eventId) {
        try {
            String url = eventsBaseUrl + "/api/v1/internal/events/" + eventId + "/existence";
            
            HttpHeaders headers = new HttpHeaders();
            headers.set("X-Service-Token", serviceToken);
            HttpEntity<Void> requestEntity = new HttpEntity<>(headers);
            
            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.GET, requestEntity, Map.class);
            
            if (response.getStatusCode() == HttpStatus.OK) {
                Map body = response.getBody();
                if (body != null
                        && Boolean.TRUE.equals(body.get("exists"))
                        && eventId.equals(body.get("eventId"))) {
                    return new EventExistence(true, body);
                }
                throw serviceUnavailable();
            } else if (response.getStatusCode() == HttpStatus.NOT_FOUND) {
                return eventNotFound(response.getBody());
            } else {
                logger.warn("Unexpected response status when verifying event existence: {}", response.getStatusCode());
                throw serviceUnavailable();
            }
        } catch (HttpClientErrorException.NotFound e) {
            return eventNotFound(e.getResponseBodyAsString());
        } catch (RestClientException e) {
            logger.warn("Error verifying event existence: {}", e.getMessage());
            throw serviceUnavailable();
        }
    }

    private EventExistence eventNotFound(Map body) {
        JsonNode error = objectMapper.valueToTree(body);
        if (error != null && "EVENT_NOT_FOUND".equals(error.path("code").asText())) {
            return new EventExistence(false, body);
        }
        throw serviceUnavailable();
    }

    private EventExistence eventNotFound(String responseBody) {
        try {
            JsonNode error = objectMapper.readTree(responseBody);
            if (error != null && "EVENT_NOT_FOUND".equals(error.path("code").asText())) {
                return new EventExistence(false, null);
            }
        } catch (JsonProcessingException e) {
            logger.warn("Invalid 404 response when verifying event existence: {}", e.getMessage());
        }
        throw serviceUnavailable();
    }

    private EventExistenceVerificationException serviceUnavailable() {
        return new EventExistenceVerificationException(
                "SERVICE_UNAVAILABLE",
                "No se pudo verificar la existencia del evento.");
    }

    public static class EventExistence {
        private final boolean exists;
        private final Map eventData;

        public EventExistence(boolean exists, Map eventData) {
            this.exists = exists;
            this.eventData = eventData;
        }

        public boolean exists() {
            return exists;
        }

        public Map getEventData() {
            return eventData;
        }
    }

    public static class EventExistenceVerificationException extends RuntimeException {
        private final String code;

        public EventExistenceVerificationException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String getCode() {
            return code;
        }
    }
}

