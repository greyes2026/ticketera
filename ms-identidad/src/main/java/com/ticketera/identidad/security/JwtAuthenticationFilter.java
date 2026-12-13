package com.ticketera.identidad.security;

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
 * Autentica la solicitud solo con un JWT RS256 enviado en {@code Authorization: Bearer}, y solo
 * dentro del ámbito recibido (las rutas que la autorización protege con JWT); fuera de él no actúa.
 * Valida localmente firma, algoritmo, vencimiento (sin tolerancia de reloj) y claims
 * ({@code sub}, {@code exp} y {@code roles} como array no vacío de roles conocidos y únicos).
 * Un token ausente o inválido deja la solicitud sin autenticar; la cadena de seguridad
 * responde entonces 401 en las rutas protegidas. No se usa sesión ni cookies.
 *
 * <p>No es un bean: se registra solo dentro de la cadena de Spring Security.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> KNOWN_ROLES = Set.of("CLIENTE", "EVENT_OWNER", "ADMINISTRADOR");

    private final PublicKey publicKey;
    private final RequestMatcher scope;

    /**
     * @param scope rutas donde se acepta Bearer; debe ser el mismo criterio que usa la autorización,
     *              para que un token válido no autentique pedidos fuera de ese ámbito.
     */
    public JwtAuthenticationFilter(PublicKey publicKey, RequestMatcher scope) {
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
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            authenticate(header.substring(BEARER_PREFIX.length()).strip()).ifPresent(authentication -> {
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(authentication);
                SecurityContextHolder.setContext(context);
                // Para el CIERRE de auditoría (userId y roles), que se registra fuera de la cadena de seguridad.
                new AuthenticatedRequestUser(String.valueOf(authentication.getPrincipal()),
                        authentication.getAuthorities().stream()
                                .map(authority -> authority.getAuthority().substring("ROLE_".length()))
                                .toList())
                        .storeIn(request);
            });
        }
        chain.doFilter(request, response);
    }

    private Optional<UsernamePasswordAuthenticationToken> authenticate(String token) {
        if (token.isEmpty()) {
            return Optional.empty();
        }
        try {
            Jws<Claims> jws = Jwts.parser().verifyWith(publicKey).build().parseSignedClaims(token);
            if (!"RS256".equals(jws.getHeader().getAlgorithm())) {
                return Optional.empty();
            }
            Claims claims = jws.getPayload();
            String subject = claims.getSubject();
            if (subject == null || subject.isBlank() || claims.getExpiration() == null) {
                return Optional.empty();
            }
            Optional<Set<String>> roles = validRoles(claims.get("roles"));
            return roles.map(values -> new UsernamePasswordAuthenticationToken(subject, null,
                    values.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList()));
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
            if (!(value instanceof String role) || !KNOWN_ROLES.contains(role) || !roles.add(role)) {
                return Optional.empty();
            }
        }
        return Optional.of(roles);
    }
}
