package com.ticketera.bitacora.security;

import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Carga obligatoria de {@code JWT_PUBLIC_KEY}: sin una clave RSA válida de al menos 2048 bits, Bitácora no inicia.
 */
class JwtPublicKeyConfigTest {

    private final JwtPublicKeyConfig config = new JwtPublicKeyConfig();

    @Test
    void sinClaveNoInicia() {
        assertThatThrownBy(() -> config.jwtPublicKey("")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no está configurada");
        assertThatThrownBy(() -> config.jwtPublicKey("   ")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> config.jwtPublicKey(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void unaClaveInvalidaNoIniciaYNoSeRegistraSuValor() {
        String invalid = "-----BEGIN PUBLIC KEY-----\nno-es-una-clave\n-----END PUBLIC KEY-----";
        assertThatThrownBy(() -> config.jwtPublicKey(invalid)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no es una clave pública RSA válida")
                .hasMessageNotContaining("no-es-una-clave");
    }

    @Test
    void unaClaveRsaCortaNoInicia() throws Exception {
        assertThatThrownBy(() -> config.jwtPublicKey(pem(rsa(1024)))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("2048");
    }

    @Test
    void unaClaveRsaValidaSeCargaTambienConSaltosDeLineaEscapados() throws Exception {
        KeyPair keyPair = rsa(2048);
        String escaped = pem(keyPair).replace("\n", "\\n");

        PublicKey key = config.jwtPublicKey(escaped);

        assertThat(key.getEncoded()).isEqualTo(keyPair.getPublic().getEncoded());
    }

    private static KeyPair rsa(int bits) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(bits);
        return generator.generateKeyPair();
    }

    private static String pem(KeyPair keyPair) {
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keyPair.getPublic().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n";
    }
}
