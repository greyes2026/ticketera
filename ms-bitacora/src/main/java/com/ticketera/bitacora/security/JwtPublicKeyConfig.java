package com.ticketera.bitacora.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Carga al iniciar la clave pública RSA (PEM X.509 / SubjectPublicKeyInfo) desde {@code JWT_PUBLIC_KEY}, usada
 * para validar localmente los JWT de la consulta administrativa (tarea 4.3). Si falta o no es válida, Bitácora no
 * inicia. El valor de la clave nunca se registra.
 */
@Configuration
public class JwtPublicKeyConfig {

    private static final int MIN_RSA_BITS = 2048;

    @Bean
    public PublicKey jwtPublicKey(@Value("${jwt.public-key:}") String pem) {
        if (pem == null || pem.isBlank()) {
            throw new IllegalStateException(
                    "JWT_PUBLIC_KEY no está configurada: se requiere una clave pública RSA en PEM.");
        }
        RSAPublicKey key;
        try {
            key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(decodePem(pem)));
        } catch (IllegalArgumentException | GeneralSecurityException | ClassCastException exception) {
            throw new IllegalStateException("JWT_PUBLIC_KEY no es una clave pública RSA válida en PEM.");
        }
        if (key.getModulus().bitLength() < MIN_RSA_BITS) {
            throw new IllegalStateException("JWT_PUBLIC_KEY debe tener al menos " + MIN_RSA_BITS + " bits.");
        }
        return key;
    }

    private static byte[] decodePem(String pem) {
        String base64 = pem
                .replace("\\n", "\n")
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(base64);
    }
}
