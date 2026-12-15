package com.ticketera.recomendaciones.security;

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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private static final Set<String> KNOWN_ROLES = Set.of("CLIENTE", "EVENT_OWNER", "ADMINISTRADOR");
    private final RSAPublicKey publicKey;
    private final RequestMatcher scope;

    public JwtAuthenticationFilter(RSAPublicKey publicKey, RequestMatcher scope) {
        this.publicKey = publicKey;
        this.scope = scope;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !scope.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            authenticate(header.substring(7).strip()).ifPresent(authentication -> {
                var context = SecurityContextHolder.createEmptyContext();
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
            Jws<Claims> signed = Jwts.parser().verifyWith(publicKey).build().parseSignedClaims(token);
            Claims claims = signed.getPayload();
            String subject = claims.getSubject();
            if (!"RS256".equals(signed.getHeader().getAlgorithm())
                    || subject == null || subject.isBlank()
                    || claims.getExpiration() == null
                    || !claims.getExpiration().toInstant().isAfter(Instant.now())) {
                return Optional.empty();
            }
            return validRoles(claims.get("roles")).map(roles ->
                    new UsernamePasswordAuthenticationToken(subject, null, roles.stream()
                            .map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList()));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Optional<Set<String>> validRoles(Object value) {
        if (!(value instanceof List<?> roles) || roles.isEmpty()) {
            return Optional.empty();
        }
        Set<String> result = new LinkedHashSet<>();
        for (Object role : roles) {
            if (!(role instanceof String name) || !KNOWN_ROLES.contains(name) || !result.add(name)) {
                return Optional.empty();
            }
        }
        return Optional.of(result);
    }
}
