package com.ticketera.identidad.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.auth.ApiErrorResponse;
import com.ticketera.identidad.common.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Escribe errores contractuales {code, message, correlationId} desde la cadena de seguridad,
 * donde todavía no interviene el manejador de excepciones de Spring MVC.
 */
final class ApiErrorWriter {

    private ApiErrorWriter() {
    }

    static void write(ObjectMapper objectMapper, HttpServletRequest request, HttpServletResponse response,
                      int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(),
                new ApiErrorResponse(code, message, CorrelationIdFilter.currentCorrelationId(request)));
    }
}
