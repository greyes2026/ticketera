package com.ticketera.eventos.config;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JwtTokenProviderTest {
    
    private KeyPair keyPair;
    private String base64DerKey;
    private String pemKey;
    private PrivateKey privateKey;
    private PublicKey publicKey;
    
    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        keyPair = keyGen.generateKeyPair();
        
        privateKey = keyPair.getPrivate();
        publicKey = keyPair.getPublic();
        
        byte[] publicKeyBytes = publicKey.getEncoded();
        base64DerKey = Base64.getEncoder().encodeToString(publicKeyBytes);
        
        pemKey = "-----BEGIN PUBLIC KEY-----\n" +
                 base64DerKey.replaceAll("(.{64})", "$1\n") +
                 "\n-----END PUBLIC KEY-----";
    }
    
    @Test
    void testLoadPublicKeyBase64Der() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        assertNotNull(provider, "JwtTokenProvider debe inicializarse con Base64 DER");
    }
    
    @Test
    void testLoadPublicKeyPem() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(pemKey);
        assertNotNull(provider, "JwtTokenProvider debe inicializarse con PEM");
    }
    
    @Test
    void testLoadPublicKeyMissing() {
        assertThrows(RuntimeException.class, () -> new JwtTokenProvider(null),
                "Debe lanzar RuntimeException si JWT_PUBLIC_KEY es null");
    }
    
    @Test
    void testLoadPublicKeyEmpty() {
        assertThrows(RuntimeException.class, () -> new JwtTokenProvider(""),
                "Debe lanzar RuntimeException si JWT_PUBLIC_KEY está vacía");
    }
    
    @Test
    void testLoadPublicKeyInvalid() {
        assertThrows(RuntimeException.class, () -> new JwtTokenProvider("invalid-base64!!!"),
                "Debe lanzar RuntimeException si JWT_PUBLIC_KEY es inválida");
    }
    
    @Test
    void testExtractUserIdValidToken() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-123")
                .claim("roles", Arrays.asList("CLIENTE"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        String userId = provider.extractUserId(token);
        
        assertEquals("user-123", userId, "Debe extraer el sub correcto");
    }
    
    @Test
    void testExtractRolesValidToken() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-456")
                .claim("roles", Arrays.asList("EVENT_OWNER", "CLIENTE"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNotNull(roles, "Roles no debe ser null");
        assertEquals(2, roles.size(), "Debe tener 2 roles");
        assertTrue(roles.contains("EVENT_OWNER"), "Debe contener EVENT_OWNER");
        assertTrue(roles.contains("CLIENTE"), "Debe contener CLIENTE");
    }
    
    @Test
    void testExtractUserIdExpiredToken() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-789")
                .claim("roles", Arrays.asList("ADMINISTRADOR"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() - 1000))
                .compact();
        
        String userId = provider.extractUserId(token);
        
        assertNull(userId, "Debe rechazar token vencido (retorna null)");
    }
    
    @Test
    void testExtractRolesExpiredToken() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-999")
                .claim("roles", Arrays.asList("CLIENTE"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() - 1000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNull(roles, "Debe rechazar token vencido (retorna null)");
    }

    @Test
    void malformedAndEmptyTokensAreRejectedWithoutThrowing() {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);

        assertNull(provider.extractUserId("malformed-token"));
        assertNull(provider.extractRoles("malformed-token"));
        assertNull(provider.extractUserId(""));
        assertNull(provider.extractRoles(""));
    }
    
    @Test
    void testExtractUserIdWrongKeySignature() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        KeyPair wrongKeyPair = keyGen.generateKeyPair();
        
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-wrong")
                .claim("roles", Arrays.asList("CLIENTE"))
                .signWith(wrongKeyPair.getPrivate(), SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        String userId = provider.extractUserId(token);
        
        assertNull(userId, "Debe rechazar token firmado con otra clave (retorna null)");
    }
    
    @Test
    void testExtractRolesWrongKeySignature() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        KeyPair wrongKeyPair = keyGen.generateKeyPair();
        
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-wrong")
                .claim("roles", Arrays.asList("EVENT_OWNER"))
                .signWith(wrongKeyPair.getPrivate(), SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNull(roles, "Debe rechazar token firmado con otra clave (retorna null)");
    }
    
    @Test
    void testExtractRolesNumericValues() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-numeric")
                .claim("roles", Arrays.asList(123, 456))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNull(roles, "Debe rechazar roles con valores numéricos (retorna null)");
    }
    
    @Test
    void testExtractRolesMixedTypes() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-mixed")
                .claim("roles", Arrays.asList("CLIENTE", 123, "EVENT_OWNER"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNull(roles, "Debe rechazar roles con tipos mixtos (retorna null)");
    }
    
    @Test
    void testExtractRolesEmptyString() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-empty")
                .claim("roles", Arrays.asList("CLIENTE", "", "EVENT_OWNER"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNull(roles, "Debe rechazar roles con cadenas vacías (retorna null)");
    }
    
    @Test
    void testExtractRolesInvalidRole() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-invalid-role")
                .claim("roles", Arrays.asList("CLIENTE", "INVALID_ROLE"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNull(roles, "Debe rechazar roles no permitidos (retorna null)");
    }
    
    @Test
    void testExtractRolesEmptyList() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-empty-list")
                .claim("roles", Arrays.asList())
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNull(roles, "Debe rechazar lista de roles vacía (retorna null)");
    }
    
    @Test
    void testExtractUserIdMissingSubClaim() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .claim("roles", Arrays.asList("CLIENTE"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        String userId = provider.extractUserId(token);
        
        assertNull(userId, "Debe rechazar token sin claim 'sub' (retorna null)");
    }
    
    @Test
    void testExtractRolesMissingRolesClaim() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-no-roles")
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNull(roles, "Debe rechazar token sin claim 'roles' (retorna null)");
    }
    
    @Test
    void testExtractRolesNotAList() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-not-list")
                .claim("roles", "CLIENTE")
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNull(roles, "Debe rechazar claim 'roles' que no es lista (retorna null)");
    }
    
    @Test
    void testValidTokenWithPemFormat() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(pemKey);
        
        String token = Jwts.builder()
                .subject("user-pem-123")
                .claim("roles", Arrays.asList("ADMINISTRADOR"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        String userId = provider.extractUserId(token);
        List<String> roles = provider.extractRoles(token);
        
        assertEquals("user-pem-123", userId, "PEM format: debe extraer sub correcto");
        assertNotNull(roles, "PEM format: roles no debe ser null");
        assertEquals(1, roles.size(), "PEM format: debe tener 1 rol");
        assertTrue(roles.contains("ADMINISTRADOR"), "PEM format: debe contener ADMINISTRADOR");
    }
    
    @Test
    void testAllowedRoles() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(base64DerKey);
        
        String token = Jwts.builder()
                .subject("user-all-roles")
                .claim("roles", Arrays.asList("CLIENTE", "EVENT_OWNER", "ADMINISTRADOR"))
                .signWith(privateKey, SignatureAlgorithm.RS256)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1800000))
                .compact();
        
        List<String> roles = provider.extractRoles(token);
        
        assertNotNull(roles, "Debe aceptar los 3 roles permitidos");
        assertEquals(3, roles.size(), "Debe contener los 3 roles");
    }
}
