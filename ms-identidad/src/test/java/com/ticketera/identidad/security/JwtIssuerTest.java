package com.ticketera.identidad.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A3.b: la base de datos impide roles duplicados (UNIQUE(user_id, role)), por lo que la
 * deduplicación de {@link JwtIssuer} solo puede verificarse de forma aislada.
 */
class JwtIssuerTest {

    @Test
    void rolesDuplicadosSeEmitenComoValoresUnicos() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        JwtIssuer issuer = new JwtIssuer(keyPair.getPrivate());

        String token = issuer.issue("user-1", List.of("CLIENTE", "CLIENTE", "EVENT_OWNER"));

        // El token debe seguir siendo válido con la clave pública correspondiente.
        assertThat(Jwts.parser().verifyWith(keyPair.getPublic()).build()
                .parseSignedClaims(token).getPayload().getSubject()).isEqualTo("user-1");

        // Se inspecciona el array JSON original para que un duplicado no quede oculto.
        JsonNode payload = new ObjectMapper().readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        List<String> roles = new ArrayList<>();
        payload.get("roles").forEach(node -> roles.add(node.asText()));

        assertThat(roles).hasSize(2);
        assertThat(roles).containsExactlyInAnyOrder("CLIENTE", "EVENT_OWNER");
    }
}
