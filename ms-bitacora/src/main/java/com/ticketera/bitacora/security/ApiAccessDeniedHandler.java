package com.ticketera.bitacora.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;

/** Responde 403 FORBIDDEN contractual ante un usuario autenticado sin el rol requerido. */
public class ApiAccessDeniedHandler implements AccessDeniedHandler {

    public static final String CODE = "FORBIDDEN";
    public static final String MESSAGE = "Permisos insuficientes.";

    private final ObjectMapper objectMapper;

    public ApiAccessDeniedHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException exception) throws IOException {
        ApiErrorWriter.write(objectMapper, request, response, HttpServletResponse.SC_FORBIDDEN, CODE, MESSAGE);
    }
}
