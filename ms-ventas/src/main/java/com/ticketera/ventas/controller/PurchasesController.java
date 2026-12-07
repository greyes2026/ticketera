package com.ticketera.ventas.controller;

import com.ticketera.ventas.dto.*;
import com.ticketera.ventas.persistence.IdempotencyKeyRepository;
import com.ticketera.ventas.service.PurchaseService;
import com.ticketera.ventas.service.SalesCloseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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

    public PurchasesController(PurchaseService purchaseService,
                              SalesCloseService salesCloseService,
                              IdempotencyKeyRepository idempotencyKeyRepository) {
        this.purchaseService = purchaseService;
        this.salesCloseService = salesCloseService;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.objectMapper = new ObjectMapper();
    }

    @PostMapping("/purchases")
    public ResponseEntity<?> createPurchase(
            @RequestBody PurchaseRequest request,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Correlation-ID", required = false) String correlationId) {

        if (correlationId == null) {
            correlationId = UUID.randomUUID().toString();
        }

        // Validate authentication and extract client ID
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            ErrorResponse error = new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", correlationId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(error);
        }

        if (idempotencyKey == null || idempotencyKey.isEmpty()) {
            ErrorResponse error = new ErrorResponse("INVALID_REQUEST", "Solicitud inválida.", correlationId);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(error);
        }

        // For now, mock JWT extraction - will be integrated with real JWT validation
        String clientId = extractClientIdFromJwt(authHeader);
        if (clientId == null) {
            ErrorResponse error = new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", correlationId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(error);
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
                Object waitedResult = waitForIdempotentResult(clientId, idempotencyKey, 10000); // 10 second timeout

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
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = "X-Service-Token", required = false) String serviceToken) {

        // Validate authentication
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            ErrorResponse error = new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", "");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(error);
        }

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

    private String extractClientIdFromJwt(String authHeader) {
        // Extract Bearer token
        String token = authHeader.substring("Bearer ".length());

        // Derive a stable client ID from the token using a hash
        // This ensures the same token always produces the same client ID
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : digest) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return "client-" + hexString.toString().substring(0, 16);
        } catch (Exception e) {
            // Fallback: use first 32 chars of token hash
            return "client-" + Integer.toHexString(token.hashCode());
        }
    }

    private boolean validateServiceToken(String serviceToken) {
        // For now, accept any non-empty token - will be replaced with real validation
        return !serviceToken.isEmpty();
    }

    private Object waitForIdempotentResult(String clientId, String idempotencyKey, long timeoutMs) {
        long startTime = System.currentTimeMillis();
        long checkInterval = 100; // Check every 100ms

        while (System.currentTimeMillis() - startTime < timeoutMs) {
            try {
                Thread.sleep(checkInterval);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }

            // Check if the original request has finished
            Optional<com.ticketera.ventas.domain.IdempotencyKey> key =
                    idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey);

            if (key.isPresent() && !"PROCESSING".equals(key.get().getResponseStatus())) {
                // Result is ready
                if ("SUCCESS".equals(key.get().getResponseStatus())) {
                    try {
                        return objectMapper.readValue(key.get().getResponseContent(), PurchaseResponse.class);
                    } catch (Exception e) {
                        logger.error("Error parsing cached response", e);
                        return null;
                    }
                } else if ("INVENTORY_UNAVAILABLE".equals(key.get().getResponseStatus())) {
                    try {
                        // Parse the error with details
                        com.fasterxml.jackson.databind.JsonNode node = objectMapper.readTree(key.get().getResponseContent());
                        if (node.has("details")) {
                            ErrorResponseWithDetails error = objectMapper.readValue(key.get().getResponseContent(), ErrorResponseWithDetails.class);
                            return error;
                        } else {
                            ErrorResponse error = objectMapper.readValue(key.get().getResponseContent(), ErrorResponse.class);
                            return error;
                        }
                    } catch (Exception e) {
                        logger.error("Error parsing cached error response", e);
                        return null;
                    }
                } else {
                    // Other error result
                    try {
                        ErrorResponse error = objectMapper.readValue(key.get().getResponseContent(), ErrorResponse.class);
                        return error;
                    } catch (Exception e) {
                        logger.error("Error parsing cached error response", e);
                        return null;
                    }
                }
            }
        }

        // Timeout reached - check one more time before returning
        Optional<com.ticketera.ventas.domain.IdempotencyKey> key =
                idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey);
        if (key.isPresent() && !"PROCESSING".equals(key.get().getResponseStatus())) {
            if ("SUCCESS".equals(key.get().getResponseStatus())) {
                try {
                    return objectMapper.readValue(key.get().getResponseContent(), PurchaseResponse.class);
                } catch (Exception e) {
                    logger.error("Error parsing cached response", e);
                    return null;
                }
            } else if ("INVENTORY_UNAVAILABLE".equals(key.get().getResponseStatus())) {
                try {
                    com.fasterxml.jackson.databind.JsonNode node = objectMapper.readTree(key.get().getResponseContent());
                    if (node.has("details")) {
                        ErrorResponseWithDetails error = objectMapper.readValue(key.get().getResponseContent(), ErrorResponseWithDetails.class);
                        return error;
                    } else {
                        ErrorResponse error = objectMapper.readValue(key.get().getResponseContent(), ErrorResponse.class);
                        return error;
                    }
                } catch (Exception e) {
                    logger.error("Error parsing cached error response", e);
                    return null;
                }
            } else {
                try {
                    ErrorResponse error = objectMapper.readValue(key.get().getResponseContent(), ErrorResponse.class);
                    return error;
                } catch (Exception e) {
                    logger.error("Error parsing cached error response", e);
                    return null;
                }
            }
        }

        return null;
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
            default:
                return HttpStatus.INTERNAL_SERVER_ERROR;
        }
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
