package com.ticketera.identidad.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tarea 1.4: rechazo de JWT_PRIVATE_KEY / JWT_PUBLIC_KEY ausentes o inválidas, validadas por separado.
 * Los mensajes nombran la variable y nunca incluyen material de la clave.
 */
class JwtKeyConfigurationTest {

    private static final KeyPair PAIR = rsa(2048);
    private static final KeyPair WEAK_PAIR = rsa(1024);

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidPrivateKeys")
    void clavePrivadaAusenteOInvalidaSeRechaza(String caso, String pem, String expectedMessage) {
        assertThatThrownBy(() -> new JwtKeyConfig().jwtPrivateKey(pem))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(expectedMessage)
                .satisfies(error -> assertNoKeyMaterial(error.getMessage(), pem));
    }

    static Stream<Arguments> invalidPrivateKeys() {
        String valid = privatePem(PAIR);
        return Stream.of(
                Arguments.of("ausente", null, "JWT_PRIVATE_KEY no está configurada"),
                Arguments.of("vacía", "", "JWT_PRIVATE_KEY no está configurada"),
                Arguments.of("en blanco", "   \n ", "JWT_PRIVATE_KEY no está configurada"),
                Arguments.of("no es PEM", "no-es-una-clave", "JWT_PRIVATE_KEY no es una clave privada RSA válida"),
                Arguments.of("PEM truncado", valid.substring(0, valid.length() / 2),
                        "JWT_PRIVATE_KEY no es una clave privada RSA válida"),
                Arguments.of("clave pública en lugar de privada", publicPem(PAIR),
                        "JWT_PRIVATE_KEY no es una clave privada RSA válida"),
                Arguments.of("RSA de 1024 bits", privatePem(WEAK_PAIR), "JWT_PRIVATE_KEY debe tener al menos 2048 bits"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidPublicKeys")
    void clavePublicaAusenteOInvalidaSeRechaza(String caso, String pem, String expectedMessage) {
        assertThatThrownBy(() -> new JwtPublicKeyConfig().jwtPublicKey(pem))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(expectedMessage)
                .satisfies(error -> assertNoKeyMaterial(error.getMessage(), pem));
    }

    static Stream<Arguments> invalidPublicKeys() {
        String valid = publicPem(PAIR);
        return Stream.of(
                Arguments.of("ausente", null, "JWT_PUBLIC_KEY no está configurada"),
                Arguments.of("vacía", "", "JWT_PUBLIC_KEY no está configurada"),
                Arguments.of("en blanco", "  ", "JWT_PUBLIC_KEY no está configurada"),
                Arguments.of("no es PEM", "no-es-una-clave", "JWT_PUBLIC_KEY no es una clave pública RSA válida"),
                Arguments.of("PEM truncado", valid.substring(0, valid.length() / 2),
                        "JWT_PUBLIC_KEY no es una clave pública RSA válida"),
                Arguments.of("clave privada en lugar de pública", privatePem(PAIR),
                        "JWT_PUBLIC_KEY no es una clave pública RSA válida"),
                Arguments.of("RSA de 1024 bits", publicPem(WEAK_PAIR), "JWT_PUBLIC_KEY debe tener al menos 2048 bits"));
    }

    @Test
    void pemEnUnaSolaLineaConSaltosEscapadosSeAcepta() {
        String privateOneLine = privatePem(PAIR).replace("\n", "\\n");
        String publicOneLine = publicPem(PAIR).replace("\n", "\\n");

        assertThat(new JwtKeyConfig().jwtPrivateKey(privateOneLine).getEncoded())
                .isEqualTo(PAIR.getPrivate().getEncoded());
        assertThat(new JwtPublicKeyConfig().jwtPublicKey(publicOneLine).getEncoded())
                .isEqualTo(PAIR.getPublic().getEncoded());
    }

    private static void assertNoKeyMaterial(String message, String pem) {
        assertThat(message).doesNotContain("-----BEGIN");
        if (pem != null && pem.strip().length() > 20) {
            String body = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            assertThat(message).doesNotContain(body.substring(0, Math.min(40, body.length())));
        }
    }

    private static String privatePem(KeyPair pair) {
        return "-----BEGIN PRIVATE KEY-----\n" + base64(pair.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n";
    }

    private static String publicPem(KeyPair pair) {
        return "-----BEGIN PUBLIC KEY-----\n" + base64(pair.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----\n";
    }

    private static String base64(byte[] bytes) {
        return Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(bytes);
    }

    private static KeyPair rsa(int bits) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(bits);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
