package com.ticketera.ventas.service;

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
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.Map;

@Service
public class EventExistenceVerificationService {

    private static final Logger logger = LoggerFactory.getLogger(EventExistenceVerificationService.class);
    private static final long TIMEOUT_MILLIS = 2000;

    private final RestTemplate restTemplate;
    private final String serviceToken;
    private final String eventsBaseUrl;

    public EventExistenceVerificationService(
            RestTemplateBuilder restTemplateBuilder,
            @Value("${service.token:}") String serviceToken,
            @Value("${ms.eventos.url:http://localhost:8082}") String eventsBaseUrl) {
        this.restTemplate = restTemplateBuilder
                .setConnectTimeout(Duration.ofMillis(TIMEOUT_MILLIS))
                .setReadTimeout(Duration.ofMillis(TIMEOUT_MILLIS))
                .build();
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
                boolean exists = body != null && (Boolean) body.getOrDefault("exists", false);
                return new EventExistence(exists, response.getBody());
            } else if (response.getStatusCode() == HttpStatus.NOT_FOUND) {
                return new EventExistence(false, response.getBody());
            } else {
                logger.warn("Unexpected response status when verifying event existence: {}", response.getStatusCode());
                throw new EventExistenceVerificationException("SERVICE_UNAVAILABLE", "No se pudo verificar la existencia del evento.");
            }
        } catch (RestClientException e) {
            logger.warn("Error verifying event existence: {}", e.getMessage());
            throw new EventExistenceVerificationException("SERVICE_UNAVAILABLE", "No se pudo verificar la existencia del evento.");
        }
    }

    public boolean hasEventStarted(String eventId) {
        try {
            String url = eventsBaseUrl + "/api/v1/events/" + eventId;
            
            ResponseEntity<Map> response = restTemplate.getForEntity(url, Map.class);
            
            if (response.getStatusCode() == HttpStatus.OK && response.getBody() != null) {
                Map body = response.getBody();
                Object startsAtObj = body.get("startsAt");
                if (startsAtObj instanceof String) {
                    java.time.OffsetDateTime startsAt = java.time.OffsetDateTime.parse((String) startsAtObj);
                    java.time.OffsetDateTime now = java.time.OffsetDateTime.now();
                    return !now.isBefore(startsAt);
                }
                return false;
            }
            return false;
        } catch (RestClientException e) {
            logger.warn("Error checking if event has started: {}", e.getMessage());
            return false;
        }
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

