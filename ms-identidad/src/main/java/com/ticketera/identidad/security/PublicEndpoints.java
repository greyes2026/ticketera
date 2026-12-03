package com.ticketera.identidad.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Rutas públicas de Identidad (sin autenticación). Lo usan la cadena de seguridad y la auditoría,
 * para que {@code authenticationResult = NOT_REQUIRED} coincida siempre con lo que la seguridad permite.
 */
@Component
public class PublicEndpoints {

    private final RequestMatcher register;
    private final RequestMatcher login;
    private final RequestMatcher all;

    public PublicEndpoints() {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        this.register = paths.matcher(HttpMethod.POST, "/api/v1/auth/register");
        this.login = paths.matcher(HttpMethod.POST, "/api/v1/auth/login");
        this.all = new OrRequestMatcher(register, login);
    }

    public RequestMatcher register() {
        return register;
    }

    public RequestMatcher login() {
        return login;
    }

    public boolean isPublic(HttpServletRequest request) {
        return all.matches(request);
    }
}
