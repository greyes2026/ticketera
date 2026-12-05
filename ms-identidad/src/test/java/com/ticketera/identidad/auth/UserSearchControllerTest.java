package com.ticketera.identidad.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import com.ticketera.identidad.support.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UserSearchControllerTest extends AbstractIntegrationTest {

    private static final String UUID_PATTERN =
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";
    private static final String ADMIN_TOKEN = TestJwt.valid(UUID.randomUUID().toString(), "ADMINISTRADOR");
    private static final String CLIENT_EMAIL = "cliente@example.test";
    private static final String ADMIN_EMAIL = "admin@example.test";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    private String clientId;

    @BeforeEach
    void createAccounts() {
        userRepository.deleteAll();
        clientId = createUser(CLIENT_EMAIL, "CLIENTE", "EVENT_OWNER");
        createUser(ADMIN_EMAIL, "ADMINISTRADOR");
    }

    @Test
    void administradorEncuentraClientePorCorreoNormalizadoSinCredenciales() throws Exception {
        search("  Cliente@Example.TEST ", ADMIN_TOKEN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(clientId))
                .andExpect(jsonPath("$.email").value(CLIENT_EMAIL))
                .andExpect(jsonPath("$.roles", hasSize(2)))
                .andExpect(jsonPath("$.roles", containsInAnyOrder("CLIENTE", "EVENT_OWNER")))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void correoInexistenteYCuentaSinRolClienteDevuelvenElMismo404() throws Exception {
        JsonNode inexistente = errorBody(search("nadie@example.test", ADMIN_TOKEN), 404, "USER_NOT_FOUND",
                "Cliente no encontrado.");
        JsonNode administrador = errorBody(search(ADMIN_EMAIL, ADMIN_TOKEN), 404, "USER_NOT_FOUND",
                "Cliente no encontrado.");

        ((ObjectNode) inexistente).remove("correlationId");
        ((ObjectNode) administrador).remove("correlationId");
        assertThat(administrador).isEqualTo(inexistente);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidEmails")
    void correoAusenteInvalidoOParcialDevuelve400(String caso, String email) throws Exception {
        errorBody(search(email, ADMIN_TOKEN), 400, "INVALID_REQUEST", "Solicitud inválida.");
    }

    static Stream<Arguments> invalidEmails() {
        return Stream.of(
                Arguments.of("sin parámetro email (listado)", null),
                Arguments.of("email vacío", ""),
                Arguments.of("búsqueda parcial sin @", "cliente"),
                Arguments.of("búsqueda parcial sin dominio", "cliente@"),
                Arguments.of("correo con espacio interno", "cli ente@example.test"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidAuthorizations")
    void jwtAusenteOInvalidoDevuelve401(String caso, String authorization) throws Exception {
        errorBody(search(CLIENT_EMAIL, null, authorization), 401, "UNAUTHORIZED",
                "Credenciales inválidas o ausentes.");
    }

    static Stream<Arguments> invalidAuthorizations() {
        String sub = UUID.randomUUID().toString();
        return Stream.of(
                Arguments.of("sin cabecera Authorization", null),
                Arguments.of("esquema distinto de Bearer", "Basic YWRtaW46YWRtaW4="),
                Arguments.of("Bearer vacío", "Bearer "),
                Arguments.of("token mal formado", "Bearer no-es-un-jwt"),
                Arguments.of("firmado con otra clave", TestJwt.bearer(TestJwt.signedWithOtherKey(sub, "ADMINISTRADOR"))),
                Arguments.of("vencido", TestJwt.bearer(TestJwt.expired(sub, "ADMINISTRADOR"))),
                Arguments.of("firmado con HS256", TestJwt.bearer(TestJwt.hs256(sub, "ADMINISTRADOR"))),
                Arguments.of("sin firma (alg none)", TestJwt.bearer(TestJwt.unsigned(sub, "ADMINISTRADOR"))),
                Arguments.of("sin sub", TestJwt.bearer(TestJwt.withoutSubject("ADMINISTRADOR"))),
                Arguments.of("sin exp", TestJwt.bearer(TestJwt.withoutExpiration(sub, "ADMINISTRADOR"))),
                Arguments.of("sin roles", TestJwt.bearer(TestJwt.withRolesClaim(sub, null))),
                Arguments.of("roles vacío", TestJwt.bearer(TestJwt.withRolesClaim(sub, List.of()))),
                Arguments.of("roles no es array", TestJwt.bearer(TestJwt.withRolesClaim(sub, "ADMINISTRADOR"))),
                Arguments.of("rol desconocido", TestJwt.bearer(TestJwt.withRolesClaim(sub, List.of("ADMINISTRADOR", "ROOT")))),
                Arguments.of("roles duplicados", TestJwt.bearer(TestJwt.withRolesClaim(sub, List.of("ADMINISTRADOR", "ADMINISTRADOR")))));
    }

    @ParameterizedTest(name = "rol {0}")
    @MethodSource("nonAdminRoles")
    void usuarioSinRolAdministradorDevuelve403(String caso, String[] roles) throws Exception {
        errorBody(search(CLIENT_EMAIL, TestJwt.valid(clientId, roles)), 403, "FORBIDDEN", "Permisos insuficientes.");
    }

    static Stream<Arguments> nonAdminRoles() {
        return Stream.of(
                Arguments.of("CLIENTE", new String[] {"CLIENTE"}),
                Arguments.of("CLIENTE y EVENT_OWNER", new String[] {"CLIENTE", "EVENT_OWNER"}));
    }

    @Test
    void autenticacionYAutorizacionSeVerificanAntesDeValidarOBuscar() throws Exception {
        // Sin token y con correo inválido: 401, no 400.
        errorBody(search("cliente@", null), 401, "UNAUTHORIZED", "Credenciales inválidas o ausentes.");
        // Sin rol Administrador y con correo inexistente: 403, no 404.
        errorBody(search("nadie@example.test", TestJwt.valid(clientId, "CLIENTE")), 403, "FORBIDDEN",
                "Permisos insuficientes.");
    }

    private JsonNode errorBody(ResultActions result, int status, String code, String message) throws Exception {
        String body = result
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").value(message))
                .andExpect(jsonPath("$.correlationId").value(matchesPattern(UUID_PATTERN)))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return objectMapper.readTree(body);
    }

    private ResultActions search(String email, String token) throws Exception {
        return search(email, token, null);
    }

    private ResultActions search(String email, String token, String rawAuthorization) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/v1/users");
        if (email != null) {
            request.param("email", email);
        }
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token));
        } else if (rawAuthorization != null) {
            request.header(HttpHeaders.AUTHORIZATION, rawAuthorization);
        }
        return mockMvc.perform(request);
    }

    private String createUser(String email, String... roles) {
        User user = new User(email, passwordEncoder.encode("clave-segura"));
        for (String role : roles) {
            user.addRole(new UserRole(user, role));
        }
        userRepository.saveAndFlush(user);
        return user.getId().toString();
    }
}
