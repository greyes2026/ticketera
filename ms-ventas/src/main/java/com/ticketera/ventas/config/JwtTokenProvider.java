package com.ticketera.ventas.config;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class JwtTokenProvider {

    private static final String ALGORITHM_RS256 = "RS256";
    private static final Set<String> ALLOWED_ROLES = new HashSet<>(
            Arrays.asList("CLIENTE", "EVENT_OWNER", "ADMINISTRADOR")
    );
    private static final String PEM_BEGIN = "-----BEGIN PUBLIC KEY-----";
    private static final String PEM_END = "-----END PUBLIC KEY-----";

    private final PublicKey publicKey;

    public JwtTokenProvider(@Value("${jwt.public-key}") String publicKeyStr) {
        try {
            if (publicKeyStr == null || publicKeyStr.trim().isEmpty()) {
                throw new RuntimeException("JWT_PUBLIC_KEY no está configurada o está vacía.");
            }

            byte[] decodedKey = publicKeyStr.contains(PEM_BEGIN)
                    ? extractBase64FromPem(publicKeyStr)
                    : Base64.getDecoder().decode(publicKeyStr);

            X509EncodedKeySpec spec = new X509EncodedKeySpec(decodedKey);
            KeyFactory factory = KeyFactory.getInstance("RSA");
            this.publicKey = factory.generatePublic(spec);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("JWT_PUBLIC_KEY inválida o no es una clave pública RSA válida: " + e.getMessage(), e);
        }
    }

    private byte[] extractBase64FromPem(String pemKey) {
        String base64 = pemKey
                .replace(PEM_BEGIN, "")
                .replace(PEM_END, "")
                .replaceAll("\\s+", "");
        return Base64.getDecoder().decode(base64);
    }

    public Claims validateAndGetClaims(String token) {
        try {
            Jws<Claims> jws = Jwts.parser()
                    .verifyWith(publicKey)
                    .build()
                    .parseSignedClaims(token);

            String alg = (String) jws.getHeader().get("alg");
            if (!ALGORITHM_RS256.equals(alg)) {
                return null;
            }

            Claims claims = jws.getPayload();
            String sub = claims.getSubject();
            if (sub == null || sub.trim().isEmpty()) {
                return null;
            }

            List<String> roles = extractValidatedRoles(claims);
            if (roles == null) {
                return null;
            }

            return claims;
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    public String extractUserId(String token) {
        Claims claims = validateAndGetClaims(token);
        return claims != null ? claims.getSubject() : null;
    }

    @SuppressWarnings("unchecked")
    public List<String> extractRoles(String token) {
        Claims claims = validateAndGetClaims(token);
        return claims != null ? extractValidatedRoles(claims) : null;
    }

    @SuppressWarnings("unchecked")
    private List<String> extractValidatedRoles(Claims claims) {
        Object rolesObj = claims.get("roles");
        if (!(rolesObj instanceof List<?> rolesList) || rolesList.isEmpty()) {
            return null;
        }
        for (Object roleObj : rolesList) {
            if (!(roleObj instanceof String role) || role.trim().isEmpty() || !ALLOWED_ROLES.contains(role)) {
                return null;
            }
        }
        return (List<String>) rolesList;
    }
}
