package com.ticketera.ventas.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.PublicKey;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Valida JWT RS256 dentro de las rutas protegidas y establece la autenticación
 * en el contexto de Spring Security.
 * Un token ausente o inválido deja la solicitud sin autenticar.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> KNOWN_ROLES =
            Set.of("CLIENTE", "EVENT_OWNER", "ADMINISTRADOR");

    private final PublicKey publicKey;
    private final RequestMatcher scope;

    public JwtAuthenticationFilter(PublicKey publicKey, RequestMatcher scope) {
        this.publicKey = publicKey;
        this.scope = scope;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !scope.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (header != null && header.startsWith(BEARER_PREFIX)) {
            authenticate(header.substring(BEARER_PREFIX.length()).strip())
                    .ifPresent(authentication -> {
                        SecurityContext context = SecurityContextHolder.createEmptyContext();
                        context.setAuthentication(authentication);
                        SecurityContextHolder.setContext(context);
                    });
        }

        chain.doFilter(request, response);
    }

    private Optional<UsernamePasswordAuthenticationToken> authenticate(String token) {
        if (token.isEmpty()) {
            return Optional.empty();
        }

        try {
            Jws<Claims> jws = Jwts.parser()
                    .verifyWith(publicKey)
                    .build()
                    .parseSignedClaims(token);

            if (!"RS256".equals(jws.getHeader().getAlgorithm())) {
                return Optional.empty();
            }

            Claims claims = jws.getPayload();
            String subject = claims.getSubject();

            if (subject == null || subject.isBlank() || claims.getExpiration() == null) {
                return Optional.empty();
            }

            Optional<Set<String>> roles = validRoles(claims.get("roles"));

            return roles.map(values -> new UsernamePasswordAuthenticationToken(
                    subject,
                    null,
                    values.stream()
                            .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                            .toList()
            ));
        } catch (JwtException | IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    private static Optional<Set<String>> validRoles(Object raw) {
        if (!(raw instanceof List<?> values) || values.isEmpty()) {
            return Optional.empty();
        }

        Set<String> roles = new LinkedHashSet<>();

        for (Object value : values) {
            if (!(value instanceof String role)
                    || !KNOWN_ROLES.contains(role)
                    || !roles.add(role)) {
                return Optional.empty();
            }
        }

        return Optional.of(roles);
    }
}
