package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.bitacora.common.ApiErrorResponse;
import com.ticketera.bitacora.common.CorrelationIdFilter;
import com.ticketera.bitacora.security.AuthenticatedRequestUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.regex.Pattern;

/**
 * Bitácora de las solicitudes HTTP del propio servicio Bitácora (tarea 4.1). Se ejecuta inmediatamente después
 * de {@link CorrelationIdFilter} y antes de la cadena de seguridad:
 * <ol>
 *   <li>inicia la medición y registra {@code INICIADA} con el correlationId de la solicitud;</li>
 *   <li>si no puede construirlo o registrarlo (outbox y publicación directa fallidas), responde 503 sin
 *       autenticar ni procesar la solicitud, y no emite {@code CIERRE};</li>
 *   <li>al terminar, incluidos rechazos de seguridad y excepciones, registra {@code CIERRE}; si eso falla,
 *       conserva la respuesta original.</li>
 * </ol>
 * Bitácora no tiene rutas públicas: sin usuario autenticado el resultado es {@code UNAUTHENTICATED}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class HttpAuditFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(HttpAuditFilter.class);
    static final String UNAVAILABLE_CODE = "SERVICE_UNAVAILABLE";
    static final String UNAVAILABLE_MESSAGE = "Servicio no disponible.";
    private static final Pattern PATH_PARAMETERS = Pattern.compile(";[^/]*");

    private final AuditEvents events;
    private final AuditRecorder recorder;
    private final ObjectMapper objectMapper;

    public HttpAuditFilter(AuditEvents events, AuditRecorder recorder, ObjectMapper objectMapper) {
        this.events = events;
        this.recorder = recorder;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long startNanos = System.nanoTime();
        String correlationId = CorrelationIdFilter.currentCorrelationId(request);

        if (!recordStarted(request, correlationId)) {
            log.error("Auditoría: no se pudo registrar INICIADA (correlationId={}); se responde 503 "
                    + "sin autenticar ni procesar la solicitud.", correlationId);
            writeServiceUnavailable(response, correlationId);
            return;
        }

        boolean failed = false;
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException | Error exception) {
            failed = true;
            throw exception;
        } finally {
            recordClosed(request, response, correlationId, startNanos, failed);
        }
    }

    /**
     * Construye y registra INICIADA. Si el evento no puede construirse tampoco puede registrarse, así que se
     * trata igual que un fallo de registro (contratos-v2.md:419: 503 sin autenticar).
     */
    private boolean recordStarted(HttpServletRequest request, String correlationId) {
        try {
            String started = events.started(correlationId, Instant.now(), request.getMethod(), routePath(request));
            return recorder.record(correlationId, AuditEvents.STARTED, started);
        } catch (RuntimeException exception) {
            log.error("Auditoría: no se pudo construir INICIADA (correlationId={}, causa={}).",
                    correlationId, exception.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Ruta de la solicitud para {@code path}: sin query string (contratos-v2.md:377) y sin parámetros de ruta
     * ({@code ;…}), que no forman parte de la ruta y pueden llevar identificadores de sesión (contratos-v2.md:508).
     */
    static String routePath(HttpServletRequest request) {
        return PATH_PARAMETERS.matcher(request.getRequestURI()).replaceAll("");
    }

    private void recordClosed(HttpServletRequest request, HttpServletResponse response, String correlationId,
                              long startNanos, boolean failed) {
        try {
            // Una excepción no controlada termina en 500 aunque el contenedor aún no lo haya escrito.
            int httpStatus = failed && !response.isCommitted() ? 500 : response.getStatus();
            long durationMs = Math.max(0, (System.nanoTime() - startNanos) / 1_000_000);
            AuthenticatedRequestUser user = AuthenticatedRequestUser.from(request);
            String closed = user != null
                    ? events.closed(correlationId, Instant.now(), user.userId(), user.roles(),
                            AuditEvents.AUTHENTICATED, httpStatus, durationMs)
                    : events.closed(correlationId, Instant.now(), null, null,
                            AuditEvents.UNAUTHENTICATED, httpStatus, durationMs);
            if (!recorder.record(correlationId, AuditEvents.CLOSED, closed)) {
                log.error("Auditoría: no se pudo registrar CIERRE (correlationId={}); se conserva la respuesta.",
                        correlationId);
            }
        } catch (RuntimeException exception) {
            log.error("Auditoría: error inesperado al registrar CIERRE (correlationId={}, causa={}); "
                    + "se conserva la respuesta.", correlationId, exception.getClass().getSimpleName());
        }
    }

    private void writeServiceUnavailable(HttpServletResponse response, String correlationId) throws IOException {
        response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(),
                new ApiErrorResponse(UNAVAILABLE_CODE, UNAVAILABLE_MESSAGE, correlationId));
    }
}
