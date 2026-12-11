package com.ticketera.ventas.controller;

import com.ticketera.ventas.dto.*;
import com.ticketera.ventas.persistence.IdempotencyKeyRepository;
import com.ticketera.ventas.service.PurchaseService;
import com.ticketera.ventas.service.SalesCloseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class PurchasesController {

    private static final Logger logger = LoggerFactory.getLogger(PurchasesController.class);

    private final PurchaseService purchaseService;
    private final SalesCloseService salesCloseService;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final ObjectMapper objectMapper;
    private final String configuredServiceToken;

    public PurchasesController(PurchaseService purchaseService,
                              SalesCloseService salesCloseService,
                              IdempotencyKeyRepository idempotencyKeyRepository,
                              @Value("${service.token:}") String configuredServiceToken) {
        this.purchaseService = purchaseService;
        this.salesCloseService = salesCloseService;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.objectMapper = new ObjectMapper();
        this.configuredServiceToken = configuredServiceToken;
    }

    @PostMapping("/purchases")
    public ResponseEntity<?> createPurchase(
            @RequestBody PurchaseRequest request,
            Authentication authentication,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Correlation-ID", required = false) String correlationId) {

        if (correlationId == null) {
            correlationId = UUID.randomUUID().toString();
        }

        if (authentication == null || !authentication.isAuthenticated()
                || authentication.getName() == null || authentication.getName().isBlank()) {
            ErrorResponse error = new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", correlationId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(error);
        }

        String clientId = authentication.getName();

        if (idempotencyKey == null || idempotencyKey.isEmpty()) {
            ErrorResponse error = new ErrorResponse("INVALID_REQUEST", "Solicitud inválida.", correlationId);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(error);
        }

        try {
            // Process purchase - returns null if waiting for concurrent processing
            PurchaseResponse response = purchaseService.processPurchase(
                    clientId,
                    idempotencyKey,
                    request,
                    correlationId
            );

            // If response is null, we're waiting for the original request
            if (response == null) {
                // Wait for the result with an acotted timeout
                IdempotentWaitResult waitResult =
                        waitForIdempotentResult(clientId, idempotencyKey, 10000); // 10 second timeout

                if (waitResult.reservationReleased()) {
                    ErrorResponse error = new ErrorResponse(
                            "SERVICE_UNAVAILABLE",
                            "No se pudo verificar la existencia del evento.",
                            correlationId);
                    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                            .header("Retry-After", "5")
                            .body(error);
                }

                Object waitedResult = waitResult.response();
                if (waitedResult == null) {
                    // Timeout: return 202 IDEMPOTENCY_REQUEST_IN_PROGRESS
                    IdempotencyProgressResponse progressResponse = new IdempotencyProgressResponse(
                            "IDEMPOTENCY_REQUEST_IN_PROGRESS",
                            "La solicitud con esta clave aún está en procesamiento.",
                            correlationId
                    );
                    return ResponseEntity.status(HttpStatus.ACCEPTED)
                            .header("Retry-After", "5")
                            .body(progressResponse);
                }

                if (waitedResult instanceof PurchaseResponse) {
                    return ResponseEntity.status(HttpStatus.CREATED).body((PurchaseResponse) waitedResult);
                } else if (waitedResult instanceof ErrorResponse) {
                    // The original request resulted in an error
                    ErrorResponse error = (ErrorResponse) waitedResult;
                    HttpStatus errorStatus = mapErrorCodeToStatus(error.getCode());
                    return ResponseEntity.status(errorStatus).body(error);
                } else if (waitedResult instanceof ErrorResponseWithDetails) {
                    // The original request resulted in an INVENTORY_UNAVAILABLE error
                    ErrorResponseWithDetails error = (ErrorResponseWithDetails) waitedResult;
                    HttpStatus errorStatus = mapErrorCodeToStatus(error.getCode());
                    return ResponseEntity.status(errorStatus).body(error);
                }

                // Fallback to 202 if we can't determine the result
                IdempotencyProgressResponse progressResponse = new IdempotencyProgressResponse(
                        "IDEMPOTENCY_REQUEST_IN_PROGRESS",
                        "La solicitud con esta clave aún está en procesamiento.",
                        correlationId
                );
                return ResponseEntity.status(HttpStatus.ACCEPTED)
                        .header("Retry-After", "5")
                        .body(progressResponse);
            }

            return ResponseEntity.status(HttpStatus.CREATED).body(response);

        } catch (PurchaseService.PurchaseException pe) {
            logger.warn("Purchase failed for clientId: {}, eventId: {}, code: {}",
                    clientId, request.getEventId(), pe.getCode());

            HttpStatus status;
            switch (pe.getCode()) {
                case "INVALID_REQUEST":
                    status = HttpStatus.BAD_REQUEST;
                    break;
                case "SALE_NOT_OPEN":
                case "CONFIGURATION_VERSION_MISMATCH":
                case "INVENTORY_UNAVAILABLE":
                case "IDEMPOTENCY_KEY_REUSED":
                    status = HttpStatus.CONFLICT;
                    break;
                case "PAYMENT_REJECTED":
                    status = HttpStatus.UNPROCESSABLE_ENTITY;
                    break;
                case "EVENT_NOT_FOUND":
                    status = HttpStatus.NOT_FOUND;
                    break;
                case "SERVICE_UNAVAILABLE":
                    status = HttpStatus.SERVICE_UNAVAILABLE;
                    break;
                default:
                    status = HttpStatus.INTERNAL_SERVER_ERROR;
            }

            if (pe.getCode().equals("INVENTORY_UNAVAILABLE") && pe.getDetails() != null) {
                ErrorResponseWithDetails error = new ErrorResponseWithDetails(
                        pe.getCode(), pe.getMessage(), correlationId, pe.getDetails()
                );
                return ResponseEntity.status(status).body(error);
            } else {
                ErrorResponse error = new ErrorResponse(pe.getCode(), pe.getMessage(), correlationId);
                return ResponseEntity.status(status).body(error);
            }

        } catch (Exception e) {
            logger.error("Unexpected error in purchase for clientId: {}, eventId: {}",
                    clientId, request.getEventId(), e);
            ErrorResponse error = new ErrorResponse("INTERNAL_ERROR", "Error interno.", correlationId);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error);
        }
    }

    @PostMapping("/internal/events/{eventId}/sales-close")
    public ResponseEntity<?> closeSales(
            @PathVariable String eventId,
            @RequestBody SalesCloseRequest request,
            @RequestHeader(value = "X-Service-Token", required = false) String serviceToken) {

        if (serviceToken == null || serviceToken.isEmpty()) {
            ErrorResponse error = new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", "");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(error);
        }

        // Validate service token
        if (!validateServiceToken(serviceToken)) {
            ErrorResponse error = new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", "");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(error);
        }

        try {
            // Validate request
            if (request.getConfigurationVersion() == null || request.getConfigurationVersion() <= 0) {
                ErrorResponse error = new ErrorResponse("INVALID_REQUEST", "Solicitud inválida.", "");
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(error);
            }

            SalesCloseResponse response = salesCloseService.closeSales(eventId, request.getConfigurationVersion());
            return ResponseEntity.ok(response);

        } catch (SalesCloseService.SalesCloseException e) {
            logger.warn("Sales close failed for eventId: {}, version: {}, code: {}",
                    eventId, request.getConfigurationVersion(), e.getCode());

            HttpStatus status;
            switch (e.getCode()) {
                case "INVALID_REQUEST":
                    status = HttpStatus.BAD_REQUEST;
                    break;
                case "EVENT_NOT_FOUND":
                    status = HttpStatus.NOT_FOUND;
                    break;
                case "EVENT_HAS_SALES":
                case "CONFIGURATION_VERSION_MISMATCH":
                    status = HttpStatus.CONFLICT;
                    break;
                default:
                    status = HttpStatus.INTERNAL_SERVER_ERROR;
            }

            ErrorResponse error = new ErrorResponse(e.getCode(), e.getMessage(), "");
            return ResponseEntity.status(status).body(error);

        } catch (Exception e) {
            logger.error("Unexpected error in sales close for eventId: {}", eventId, e);
            ErrorResponse error = new ErrorResponse("INTERNAL_ERROR", "Error interno.", "");
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error);
        }
    }

    private boolean validateServiceToken(String serviceToken) {
        if (configuredServiceToken == null || configuredServiceToken.isBlank()
                || serviceToken == null || serviceToken.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                configuredServiceToken.getBytes(StandardCharsets.UTF_8),
                serviceToken.getBytes(StandardCharsets.UTF_8));
    }

    private IdempotentWaitResult waitForIdempotentResult(
            String clientId, String idempotencyKey, long timeoutMs) {
        long startTime = System.currentTimeMillis();
        long checkInterval = 100; // Check every 100ms

        while (System.currentTimeMillis() - startTime < timeoutMs) {
            try {
                Thread.sleep(checkInterval);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new IdempotentWaitResult(null, false);
            }

            // Check if the original request has finished
            Optional<com.ticketera.ventas.domain.IdempotencyKey> key =
                    idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey);

            if (key.isEmpty()) {
                return new IdempotentWaitResult(null, true);
            }
            if (key.isPresent() && !"PROCESSING".equals(key.get().getResponseStatus())) {
                return new IdempotentWaitResult(readIdempotentResult(key.get()), false);
            }
        }

        // Timeout reached - check one more time before returning
        Optional<com.ticketera.ventas.domain.IdempotencyKey> key =
                idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey);
        if (key.isEmpty()) {
            return new IdempotentWaitResult(null, true);
        }
        if (!"PROCESSING".equals(key.get().getResponseStatus())) {
            return new IdempotentWaitResult(readIdempotentResult(key.get()), false);
        }
        return new IdempotentWaitResult(null, false);
    }

    private Object readIdempotentResult(com.ticketera.ventas.domain.IdempotencyKey key) {
        try {
            if ("SUCCESS".equals(key.getResponseStatus())) {
                return objectMapper.readValue(key.getResponseContent(), PurchaseResponse.class);
            }
            if ("INVENTORY_UNAVAILABLE".equals(key.getResponseStatus())) {
                com.fasterxml.jackson.databind.JsonNode node =
                        objectMapper.readTree(key.getResponseContent());
                if (node.has("details")) {
                    return objectMapper.readValue(
                            key.getResponseContent(), ErrorResponseWithDetails.class);
                }
            }
            return objectMapper.readValue(key.getResponseContent(), ErrorResponse.class);
        } catch (Exception e) {
            logger.error("Error parsing cached idempotency response", e);
            return null;
        }
    }

    private HttpStatus mapErrorCodeToStatus(String code) {
        switch (code) {
            case "INVALID_REQUEST":
                return HttpStatus.BAD_REQUEST;
            case "SALE_NOT_OPEN":
            case "CONFIGURATION_VERSION_MISMATCH":
            case "INVENTORY_UNAVAILABLE":
            case "IDEMPOTENCY_KEY_REUSED":
                return HttpStatus.CONFLICT;
            case "PAYMENT_REJECTED":
                return HttpStatus.UNPROCESSABLE_ENTITY;
            case "EVENT_NOT_FOUND":
                return HttpStatus.NOT_FOUND;
            case "SERVICE_UNAVAILABLE":
                return HttpStatus.SERVICE_UNAVAILABLE;
            default:
                return HttpStatus.INTERNAL_SERVER_ERROR;
        }
    }

    private record IdempotentWaitResult(Object response, boolean reservationReleased) {
    }

    public static class IdempotencyProgressResponse {
        private String code;
        private String message;
        private String correlationId;

        public IdempotencyProgressResponse(String code, String message, String correlationId) {
            this.code = code;
            this.message = message;
            this.correlationId = correlationId;
        }

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getMessage() {
            return message;
        }

        public void setMessage(String message) {
            this.message = message;
        }

        public String getCorrelationId() {
            return correlationId;
        }

        public void setCorrelationId(String correlationId) {
            this.correlationId = correlationId;
        }
    }
}
