package com.ticketera.identidad.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LoginControllerTest extends AbstractIntegrationTest {

    private static final String UUID_PATTERN =
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";
    private static final String EMAIL = "persona@example.test";
    // 7 caracteres: válida para login aunque el registro exige al menos 8.
    private static final String PASSWORD = "clave12";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    private String userId;

    @BeforeEach
    void createClient() {
        userRepository.deleteAll();
        User user = new User(EMAIL, passwordEncoder.encode(PASSWORD));
        user.addRole(new UserRole(user, "CLIENTE"));
        userRepository.saveAndFlush(user);
        userId = user.getId().toString();
    }

    @Test
    void loginValidoDevuelveJwtRs256ConSubRolesYVencimientoATreintaMinutos() throws Exception {
        Instant before = Instant.now();
        String token = login("  Persona@Example.TEST ", PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(1800))
                .andReturn().getResponse().getContentAsString();
        Instant after = Instant.now();

        String accessToken = objectMapper.readTree(token).get("accessToken").asText();
        Jws<Claims> jws = parse(accessToken, JWT_KEY_PAIR.getPublic());

        assertThat(jws.getHeader().getAlgorithm()).isEqualTo("RS256");
        assertThat(jws.getPayload().getSubject()).isEqualTo(userId);
        assertThat(jws.getPayload().get("roles", List.class)).containsExactly("CLIENTE");
        long exp = jws.getPayload().getExpiration().toInstant().getEpochSecond();
        assertThat(exp).isBetween(before.getEpochSecond() + 1800 - 1, after.getEpochSecond() + 1800 + 1);
    }

    @Test
    void tokenEmitidoNoSeValidaConOtraClavePublica() throws Exception {
        String accessToken = validAccessToken();
        PublicKey otherKey = generateRsaKeyPair().getPublic();

        assertThatThrownBy(() -> parse(accessToken, otherKey)).isInstanceOf(SignatureException.class);
    }

    @Test
    void tokenEmitidoConPayloadAlteradoNoSeValida() throws Exception {
        String[] parts = validAccessToken().split("\\.");
        Base64.Decoder decoder = Base64.getUrlDecoder();
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();

        JsonNode payload = objectMapper.readTree(decoder.decode(parts[1]));
        ((com.fasterxml.jackson.databind.node.ObjectNode) payload)
                .putArray("roles").add("CLIENTE").add("ADMINISTRADOR");
        String tampered = parts[0] + "."
                + encoder.encodeToString(objectMapper.writeValueAsBytes(payload)) + "."
                + parts[2];

        assertThatThrownBy(() -> parse(tampered, JWT_KEY_PAIR.getPublic()))
                .isInstanceOf(SignatureException.class);
    }

    @Test
    void contrasenaIncorrectaDevuelve401SinToken() throws Exception {
        expectInvalidCredentials(login(EMAIL, "otraClave"));
    }

    @Test
    void correoNoRegistradoDevuelveElMismo401SinToken() throws Exception {
        expectInvalidCredentials(login("nadie@example.test", PASSWORD));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidRequests")
    void datosInvalidosDevuelven400SinToken(String caso, String email, String password) throws Exception {
        login(email, password)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("Solicitud inválida."))
                .andExpect(jsonPath("$.correlationId").value(matchesPattern(UUID_PATTERN)))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of("contraseña vacía", EMAIL, ""),
                Arguments.of("contraseña de 73 bytes UTF-8", EMAIL, "a".repeat(73)),
                Arguments.of("correo sin @", "persona.example.test", PASSWORD),
                Arguments.of("correo ausente", null, PASSWORD),
                Arguments.of("contraseña ausente", EMAIL, null));
    }

    private void expectInvalidCredentials(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Correo electrónico o contraseña inválidos."))
                .andExpect(jsonPath("$.correlationId").value(matchesPattern(UUID_PATTERN)))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    private String validAccessToken() throws Exception {
        String body = login(EMAIL, PASSWORD)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("accessToken").asText();
    }

    private ResultActions login(String email, String password) throws Exception {
        Map<String, String> body = new LinkedHashMap<>();
        if (email != null) {
            body.put("email", email);
        }
        if (password != null) {
            body.put("password", password);
        }
        return mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .characterEncoding(StandardCharsets.UTF_8)
                .content(objectMapper.writeValueAsString(body)));
    }

    private static Jws<Claims> parse(String token, PublicKey publicKey) {
        return Jwts.parser().verifyWith(publicKey).build().parseSignedClaims(token);
    }
}
