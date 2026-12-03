package com.ticketera.identidad.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Construye los eventos JSON de auditoría con los campos de contratos-v2.md (sección 3). Solo incluye
 * datos de la solicitud (método, ruta sin query, estado, duración, usuario y roles autenticados):
 * nunca cuerpos, query strings, cabeceras, contraseñas ni tokens.
 */
@Component
public class AuditEvents {

    public static final String SERVICE = "identity";
    public static final String STARTED = "INICIADA";
    public static final String CLOSED = "CIERRE";

    public static final String AUTHENTICATED = "AUTHENTICATED";
    public static final String UNAUTHENTICATED = "UNAUTHENTICATED";
    public static final String NOT_REQUIRED = "NOT_REQUIRED";

    /** contratos-v2.md:8: ISO 8601 con desplazamiento UTC exacto -03:00. */
    static final ZoneOffset OFFSET = ZoneOffset.ofHours(-3);
    private static final DateTimeFormatter OCCURRED_AT = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final ObjectMapper objectMapper;

    public AuditEvents(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String started(String correlationId, Instant occurredAt, String method, String path) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("correlationId", correlationId);
        event.put("eventType", STARTED);
        event.put("service", SERVICE);
        event.put("occurredAt", format(occurredAt));
        event.put("method", method);
        event.put("path", path);
        return toJson(event);
    }

    /**
     * @param userId y {@code roles} solo cuando la solicitud quedó autenticada; si no, {@code null}.
     */
    public String closed(String correlationId, Instant occurredAt, String userId, List<String> roles,
                         String authenticationResult, int httpStatus, long durationMs) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("correlationId", correlationId);
        // Identidad no tiene rutas internas: nunca hay un padre validado.
        event.put("parentCorrelationId", null);
        event.put("eventType", CLOSED);
        event.put("service", SERVICE);
        event.put("occurredAt", format(occurredAt));
        if (userId != null) {
            event.put("userId", userId);
            event.put("roles", roles);
        }
        event.put("authenticationResult", authenticationResult);
        event.put("httpStatus", httpStatus);
        event.put("durationMs", durationMs);
        return toJson(event);
    }

    private static String format(Instant instant) {
        return OCCURRED_AT.format(instant.atOffset(OFFSET));
    }

    private String toJson(Map<String, Object> event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("No se pudo serializar el evento de auditoría.", exception);
        }
    }
}
