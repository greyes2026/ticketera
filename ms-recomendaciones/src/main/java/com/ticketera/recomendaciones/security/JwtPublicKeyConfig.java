package com.ticketera.recomendaciones.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

@Configuration
public class JwtPublicKeyConfig {
    private static final String BEGIN = "-----BEGIN PUBLIC KEY-----";
    private static final String END = "-----END PUBLIC KEY-----";

    @Bean
    public RSAPublicKey jwtPublicKey(@Value("${jwt.public-key:}") String configuredKey) {
        if (configuredKey == null || configuredKey.isBlank()) {
            throw new IllegalStateException("JWT_PUBLIC_KEY debe contener una clave pública RSA PEM.");
        }

        RSAPublicKey key;
        try {
            String pem = configuredKey.replace("\\n", "\n").strip();
            if (!pem.startsWith(BEGIN) || !pem.endsWith(END)) {
                throw new IllegalArgumentException();
            }
            String encoded = pem.substring(BEGIN.length(), pem.length() - END.length())
                    .replaceAll("\\s", "");
            key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(encoded)));
        } catch (IllegalArgumentException | GeneralSecurityException | ClassCastException e) {
            throw new IllegalStateException("JWT_PUBLIC_KEY no es una clave pública RSA PEM válida.");
        }
        if (key.getModulus().bitLength() < 2048) {
            throw new IllegalStateException("JWT_PUBLIC_KEY debe tener al menos 2048 bits.");
        }
        return key;
    }
}
