package com.ticketera.bitacora.support;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;

import java.security.PrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
 * Genera JWT para las pruebas de Bitácora con la clave de {@link AbstractIntegrationTest}, incluidas variantes
 * inválidas. Las claves existen solo en memoria.
 */
public final class TestJwt {

    private static final Duration TTL = Duration.ofMinutes(30);

    private TestJwt() {
    }

    public static String bearer(String token) {
        return "Bearer " + token;
    }

    /** Token válido firmado con la clave configurada en Bitácora. */
    public static String valid(String subject, String... roles) {
        return build(AbstractIntegrationTest.JWT_KEY_PAIR.getPrivate(), subject, List.of(roles),
                Instant.now().plus(TTL));
    }

    public static String signedWithOtherKey(String subject, String... roles) {
        return build(AbstractIntegrationTest.generateRsaKeyPair().getPrivate(), subject, List.of(roles),
                Instant.now().plus(TTL));
    }

    public static String expired(String subject, String... roles) {
        return build(AbstractIntegrationTest.JWT_KEY_PAIR.getPrivate(), subject, List.of(roles),
                Instant.now().minusSeconds(60));
    }

    public static String withoutSubject(String... roles) {
        return build(AbstractIntegrationTest.JWT_KEY_PAIR.getPrivate(), null, List.of(roles),
                Instant.now().plus(TTL));
    }

    public static String withoutExpiration(String subject, String... roles) {
        return build(AbstractIntegrationTest.JWT_KEY_PAIR.getPrivate(), subject, List.of(roles), null);
    }

    /** {@code roles} con un valor arbitrario: lista con duplicados, rol desconocido, no-array, etc. */
    public static String withRolesClaim(String subject, Object roles) {
        return build(AbstractIntegrationTest.JWT_KEY_PAIR.getPrivate(), subject, roles, Instant.now().plus(TTL));
    }

    /** Firmado con HS256 en lugar de RS256. */
    public static String hs256(String subject, String... roles) {
        return Jwts.builder()
                .subject(subject)
                .claim("roles", List.of(roles))
                .expiration(Date.from(Instant.now().plus(TTL)))
                .signWith(Jwts.SIG.HS256.key().build())
                .compact();
    }

    /** Token sin firma ({@code alg: none}). */
    public static String unsigned(String subject, String... roles) {
        return Jwts.builder()
                .subject(subject)
                .claim("roles", List.of(roles))
                .expiration(Date.from(Instant.now().plus(TTL)))
                .compact();
    }

    private static String build(PrivateKey key, String subject, Object roles, Instant expiration) {
        JwtBuilder builder = Jwts.builder();
        if (subject != null) {
            builder.subject(subject);
        }
        if (roles != null) {
            builder.claim("roles", roles);
        }
        if (expiration != null) {
            builder.expiration(Date.from(expiration));
        }
        return builder.signWith(key, Jwts.SIG.RS256).compact();
    }
}
