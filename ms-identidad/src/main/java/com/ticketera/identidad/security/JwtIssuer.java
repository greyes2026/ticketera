package com.ticketera.identidad.security;

import io.jsonwebtoken.Jwts;
import org.springframework.stereotype.Component;

import java.security.PrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.List;

/**
 * Emite JWT RS256 con los claims contractuales {@code sub}, {@code roles} y {@code exp}.
 */
@Component
public class JwtIssuer {

    public static final Duration TOKEN_TTL = Duration.ofMinutes(30);

    private final PrivateKey privateKey;

    public JwtIssuer(PrivateKey jwtPrivateKey) {
        this.privateKey = jwtPrivateKey;
    }

    public String issue(String userId, Collection<String> roles) {
        Instant expiresAt = Instant.now().plus(TOKEN_TTL);
        List<String> uniqueRoles = roles.stream().distinct().toList();
        return Jwts.builder()
                .subject(userId)
                .claim("roles", uniqueRoles)
                .expiration(Date.from(expiresAt))
                .signWith(privateKey, Jwts.SIG.RS256)
                .compact();
    }
}
