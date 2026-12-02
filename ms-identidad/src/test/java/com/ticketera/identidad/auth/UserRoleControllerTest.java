package com.ticketera.identidad.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import com.ticketera.identidad.support.TestJwt;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UserRoleControllerTest extends AbstractIntegrationTest {

    private static final String UUID_PATTERN =
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";
    private static final String CLIENT_EMAIL = "cliente@example.test";
    private static final String CLIENT_PASSWORD = "clave-segura";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private String clientId;
    private String adminId;
    private String adminToken;

    @BeforeEach
    void createAccounts() {
        userRepository.deleteAll();
        clientId = createUser(CLIENT_EMAIL, "CLIENTE");
        adminId = createUser("admin@example.test", "ADMINISTRADOR");
        adminToken = TestJwt.valid(adminId, "ADMINISTRADOR");
    }

    @Test
    void asignacionEsIdempotenteYConservaCliente() throws Exception {
        for (int vez = 1; vez <= 2; vez++) {
            expectRoles(roleRequest(HttpMethod.PUT, clientId, "EVENT_OWNER", adminToken), "CLIENTE", "EVENT_OWNER");
        }
        assertThat(storedRoles(clientId)).containsExactlyInAnyOrder("CLIENTE", "EVENT_OWNER");
    }

    @Test
    void revocacionEsIdempotenteYConservaCliente() throws Exception {
        roleRequest(HttpMethod.PUT, clientId, "EVENT_OWNER", adminToken).andExpect(status().isOk());

        for (int vez = 1; vez <= 2; vez++) {
            expectRoles(roleRequest(HttpMethod.DELETE, clientId, "EVENT_OWNER", adminToken), "CLIENTE");
        }
        assertThat(storedRoles(clientId)).containsExactly("CLIENTE");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PUT", "DELETE"})
    void destinatarioInexistenteOSinRolClienteDevuelve404UserNotFound(String method) throws Exception {
        HttpMethod httpMethod = HttpMethod.valueOf(method);
        expectError(roleRequest(httpMethod, UUID.randomUUID().toString(), "EVENT_OWNER", adminToken),
                404, "USER_NOT_FOUND", "Cliente no encontrado.");
        expectError(roleRequest(httpMethod, adminId, "EVENT_OWNER", adminToken),
                404, "USER_NOT_FOUND", "Cliente no encontrado.");
        assertThat(storedRoles(adminId)).containsExactly("ADMINISTRADOR");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PUT", "DELETE"})
    void userIdInvalidoDevuelve400(String method) throws Exception {
        for (String invalid : List.of("no-es-uuid", "123", "1-1-1-1-1")) {
            expectError(roleRequest(HttpMethod.valueOf(method), invalid, "EVENT_OWNER", adminToken),
                    400, "INVALID_REQUEST", "Solicitud inválida.");
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PUT", "DELETE"})
    void rolesDistintosDeEventOwnerDevuelven404NotFoundSinModificarNada(String method) throws Exception {
        HttpMethod httpMethod = HttpMethod.valueOf(method);
        for (String role : List.of("ADMINISTRADOR", "CLIENTE", "event_owner", "FOO")) {
            expectError(roleRequest(httpMethod, clientId, role, adminToken), 404, "NOT_FOUND", "Recurso no encontrado.");
        }
        assertThat(storedRoles(clientId)).containsExactly("CLIENTE");
        assertThat(storedRoles(adminId)).containsExactly("ADMINISTRADOR");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PUT", "DELETE"})
    void sinJwtOJwtInvalidoDevuelve401AntesDeValidarParametros(String method) throws Exception {
        HttpMethod httpMethod = HttpMethod.valueOf(method);
        String sub = UUID.randomUUID().toString();
        expectUnauthorized(roleRequest(httpMethod, clientId, "EVENT_OWNER", null));
        expectUnauthorized(roleRequest(httpMethod, clientId, "EVENT_OWNER", TestJwt.expired(sub, "ADMINISTRADOR")));
        expectUnauthorized(roleRequest(httpMethod, clientId, "EVENT_OWNER",
                TestJwt.signedWithOtherKey(sub, "ADMINISTRADOR")));
        // Autenticación antes que validación de parámetros y que la ruta de rol inexistente.
        expectUnauthorized(roleRequest(httpMethod, "no-es-uuid", "EVENT_OWNER", null));
        expectUnauthorized(roleRequest(httpMethod, clientId, "ADMINISTRADOR", null));
        assertThat(storedRoles(clientId)).containsExactly("CLIENTE");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PUT", "DELETE"})
    void sinRolAdministradorDevuelve403AntesDeBuscarOValidar(String method) throws Exception {
        HttpMethod httpMethod = HttpMethod.valueOf(method);
        String clientToken = TestJwt.valid(clientId, "CLIENTE", "EVENT_OWNER");
        expectForbidden(roleRequest(httpMethod, clientId, "EVENT_OWNER", clientToken));
        expectForbidden(roleRequest(httpMethod, UUID.randomUUID().toString(), "EVENT_OWNER", clientToken));
        expectForbidden(roleRequest(httpMethod, "no-es-uuid", "EVENT_OWNER", clientToken));
        expectForbidden(roleRequest(httpMethod, clientId, "ADMINISTRADOR", clientToken));
        assertThat(storedRoles(clientId)).containsExactly("CLIENTE");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PUT", "DELETE"})
    void sesionConContextoDeAdministradorNoAutentica(String method) throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(new UsernamePasswordAuthenticationToken(adminId, null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMINISTRADOR")))));

        expectUnauthorized(mockMvc.perform(request(HttpMethod.valueOf(method),
                "/api/v1/users/{userId}/roles/EVENT_OWNER", clientId).session(session)));
        assertThat(storedRoles(clientId)).containsExactly("CLIENTE");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PUT", "DELETE"})
    void cookiesNoAutentican(String method) throws Exception {
        expectUnauthorized(mockMvc.perform(request(HttpMethod.valueOf(method),
                "/api/v1/users/{userId}/roles/EVENT_OWNER", clientId)
                .cookie(new Cookie("JSESSIONID", "sesion-de-administrador"),
                        new Cookie("access_token", adminToken))));
        assertThat(storedRoles(clientId)).containsExactly("CLIENTE");
    }

    @Test
    void operacionesExitosasNoCreanSesionNiCookies() throws Exception {
        for (HttpMethod method : List.of(HttpMethod.PUT, HttpMethod.DELETE)) {
            MvcResult result = roleRequest(method, clientId, "EVENT_OWNER", adminToken)
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(result.getRequest().getSession(false)).isNull();
            assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        }
    }

    @Test
    void exencionCsrfSoloCubrePutYDeleteDeRoles() throws Exception {
        // PUT y DELETE con Bearer funcionan sin token CSRF (ya verificado en los casos 200).
        // Otro método de cambio de estado sobre la misma ruta sigue protegido por CSRF.
        mockMvc.perform(post("/api/v1/users/{userId}/roles/EVENT_OWNER", clientId)
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken)))
                .andExpect(status().isForbidden());
        assertThat(storedRoles(clientId)).containsExactly("CLIENTE");
    }

    @Test
    void rutasInexistentesFueraDeUsuariosConservanLaRespuestaPorDefecto() throws Exception {
        // Las respuestas 401/403 contractuales se limitan a /api/v1/users/**. Fuera de ese ámbito se
        // conserva lo medido en 9bb9934 (antes de la 1.3): 403 con cuerpo vacío.
        MvcResult result = mockMvc.perform(request(HttpMethod.GET, "/api/v1/no-existe"))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).isEmpty();
    }

    @Test
    void bearerValidoNoAutenticaFueraDeUsuarios() throws Exception {
        // La autenticación Bearer de la 1.3 se limita a /api/v1/users/**: un token válido, incluso de
        // Administrador, no autentica otra ruta, que conserva el 403 con cuerpo vacío medido en 9bb9934.
        // Se usa GET porque CSRF rechaza antes POST/PUT/DELETE y ocultaría si el Bearer autenticó.
        MvcResult result = mockMvc.perform(request(HttpMethod.GET, "/api/v1/no-existe")
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken)))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).isEmpty();
    }

    @Test
    void cambioDeRolSeReflejaEnElSiguienteLoginSinAlterarTokensEmitidos() throws Exception {
        String tokenAnterior = loginToken();
        assertThat(tokenRoles(tokenAnterior)).containsExactly("CLIENTE");

        roleRequest(HttpMethod.PUT, clientId, "EVENT_OWNER", adminToken).andExpect(status().isOk());

        assertThat(tokenRoles(loginToken())).containsExactlyInAnyOrder("CLIENTE", "EVENT_OWNER");
        assertThat(tokenRoles(tokenAnterior)).containsExactly("CLIENTE");
    }

    private void expectRoles(ResultActions result, String... roles) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(clientId))
                .andExpect(jsonPath("$.roles", hasSize(roles.length)))
                .andExpect(jsonPath("$.roles", containsInAnyOrder((Object[]) roles)));
    }

    private void expectUnauthorized(ResultActions result) throws Exception {
        expectError(result, 401, "UNAUTHORIZED", "Credenciales inválidas o ausentes.");
    }

    private void expectForbidden(ResultActions result) throws Exception {
        expectError(result, 403, "FORBIDDEN", "Permisos insuficientes.");
    }

    private void expectError(ResultActions result, int status, String code, String message) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").value(message))
                .andExpect(jsonPath("$.correlationId").value(matchesPattern(UUID_PATTERN)))
                .andExpect(jsonPath("$.roles").doesNotExist());
    }

    private ResultActions roleRequest(HttpMethod method, String userId, String role, String token) throws Exception {
        MockHttpServletRequestBuilder request = request(method, "/api/v1/users/{userId}/roles/{role}", userId, role);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token));
        }
        return mockMvc.perform(request);
    }

    private List<String> storedRoles(String userId) {
        return jdbcTemplate.queryForList("SELECT role FROM user_roles WHERE user_id = ?", String.class,
                UUID.fromString(userId));
    }

    private String loginToken() throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                java.util.Map.of("email", CLIENT_EMAIL, "password", CLIENT_PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("accessToken").asText();
    }

    @SuppressWarnings("unchecked")
    private static List<String> tokenRoles(String token) {
        return Jwts.parser().verifyWith(JWT_KEY_PAIR.getPublic()).build()
                .parseSignedClaims(token).getPayload().get("roles", List.class);
    }

    private String createUser(String email, String... roles) {
        User user = new User(email, passwordEncoder.encode(CLIENT_PASSWORD));
        for (String role : roles) {
            user.addRole(new UserRole(user, role));
        }
        userRepository.saveAndFlush(user);
        return user.getId().toString();
    }
}
