package com.ticketera.ventas.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
public class ServiceTokenValidator {
    private final String configuredToken;

    public ServiceTokenValidator(@Value("${service.token:}") String configuredToken) {
        this.configuredToken = configuredToken;
    }

    public boolean isValid(String token) {
        if (configuredToken == null || configuredToken.isBlank() || token == null || token.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                configuredToken.getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
    }
}
