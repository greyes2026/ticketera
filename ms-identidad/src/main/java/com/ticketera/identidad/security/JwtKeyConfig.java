package com.ticketera.identidad.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/**
 * Carga al iniciar la clave privada RSA (PEM PKCS#8) desde {@code JWT_PRIVATE_KEY}.
 * Si falta o no es válida, Identidad no inicia. El valor de la clave nunca se registra.
 */
@Configuration
public class JwtKeyConfig {

    private static final int MIN_RSA_BITS = 2048;

    @Bean
    public PrivateKey jwtPrivateKey(@Value("${jwt.private-key:}") String pem) {
        if (pem == null || pem.isBlank()) {
            throw new IllegalStateException(
                    "JWT_PRIVATE_KEY no está configurada: se requiere una clave privada RSA en PEM PKCS#8.");
        }
        RSAPrivateKey key;
        try {
            key = (RSAPrivateKey) KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(decodePem(pem)));
        } catch (IllegalArgumentException | GeneralSecurityException | ClassCastException exception) {
            throw new IllegalStateException(
                    "JWT_PRIVATE_KEY no es una clave privada RSA válida en PEM PKCS#8.");
        }
        if (key.getModulus().bitLength() < MIN_RSA_BITS) {
            throw new IllegalStateException("JWT_PRIVATE_KEY debe tener al menos " + MIN_RSA_BITS + " bits.");
        }
        return key;
    }

    private static byte[] decodePem(String pem) {
        String base64 = pem
                .replace("\\n", "\n")
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(base64);
    }
}
