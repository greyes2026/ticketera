package com.ticketera.bitacora.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

/** Responde 401 UNAUTHORIZED contractual ante un JWT ausente o inválido. */
public class ApiAuthenticationEntryPoint implements AuthenticationEntryPoint {

    public static final String CODE = "UNAUTHORIZED";
    public static final String MESSAGE = "Credenciales inválidas o ausentes.";

    private final ObjectMapper objectMapper;

    public ApiAuthenticationEntryPoint(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException exception) throws IOException {
        ApiErrorWriter.write(objectMapper, request, response, HttpServletResponse.SC_UNAUTHORIZED, CODE, MESSAGE);
    }
}
