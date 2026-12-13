package com.ticketera.eventos.config;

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
import java.util.Map;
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
            
            byte[] decodedKey;
            if (publicKeyStr.contains(PEM_BEGIN)) {
                decodedKey = extractBase64FromPem(publicKeyStr);
            } else {
                decodedKey = Base64.getDecoder().decode(publicKeyStr);
            }
            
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
    
    public String extractUserId(String token) {
        try {
            Jws<Claims> jws = parseAndValidateToken(token);
            Claims claims = jws.getPayload();
            
            String sub = claims.getSubject();
            if (sub == null || sub.trim().isEmpty()) {
                return null;
            }
            
            return sub;
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }
    
    @SuppressWarnings("unchecked")
    public List<String> extractRoles(String token) {
        try {
            Jws<Claims> jws = parseAndValidateToken(token);
            Claims claims = jws.getPayload();
            
            Object rolesObj = claims.get("roles");
            if (rolesObj == null) {
                return null;
            }
            
            if (!(rolesObj instanceof List)) {
                return null;
            }
            
            List<?> rolesList = (List<?>) rolesObj;
            
            if (rolesList.isEmpty()) {
                return null;
            }
            
            for (Object roleObj : rolesList) {
                if (!(roleObj instanceof String)) {
                    return null;
                }
                String role = (String) roleObj;
                if (role.trim().isEmpty()) {
                    return null;
                }
                if (!ALLOWED_ROLES.contains(role)) {
                    return null;
                }
            }
            
            return (List<String>) rolesList;
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }
    
    private Jws<Claims> parseAndValidateToken(String token) {
        Jws<Claims> jws = Jwts.parser()
                .verifyWith(publicKey)
                .build()
                .parseSignedClaims(token);
        
        Map<String, ?> header = jws.getHeader();
        String alg = (String) header.get("alg");
        
        if (!ALGORITHM_RS256.equals(alg)) {
            throw new JwtException("Algoritmo JWT inválido. Se requiere RS256, pero se recibió: " + alg);
        }
        
        Claims claims = jws.getPayload();
        
        String sub = claims.getSubject();
        if (sub == null || sub.trim().isEmpty()) {
            throw new JwtException("Claim 'sub' ausente o vacío.");
        }
        
        Object rolesObj = claims.get("roles");
        if (rolesObj == null) {
            throw new JwtException("Claim 'roles' ausente.");
        }
        
        if (!(rolesObj instanceof List)) {
            throw new JwtException("Claim 'roles' debe ser una lista.");
        }
        
        List<?> rolesList = (List<?>) rolesObj;
        if (rolesList.isEmpty()) {
            throw new JwtException("Claim 'roles' no puede estar vacío.");
        }
        
        for (Object roleObj : rolesList) {
            if (!(roleObj instanceof String)) {
                throw new JwtException("Claim 'roles' contiene valores no-string.");
            }
            String role = (String) roleObj;
            if (role.trim().isEmpty()) {
                throw new JwtException("Claim 'roles' contiene valores vacíos.");
            }
            if (!ALLOWED_ROLES.contains(role)) {
                throw new JwtException("Claim 'roles' contiene rol no permitido: " + role);
            }
        }
        
        return jws;
    }
}
