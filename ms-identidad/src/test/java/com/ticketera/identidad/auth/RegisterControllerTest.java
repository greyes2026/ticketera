package com.ticketera.identidad.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class RegisterControllerTest {

    private static final String UUID_PATTERN =
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private MockMvc mockMvc;

    @MockitoSpyBean
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        userRepository.deleteAll();
    }

    @Test
    void registroExitosoDevuelve201ConCorreoNormalizadoYSoloRolCliente() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("  Persona@Example.TEST  ", "contraseña")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(matchesPattern(UUID_PATTERN)))
                .andExpect(jsonPath("$.email").value("persona@example.test"))
                .andExpect(jsonPath("$.roles", hasSize(1)))
                .andExpect(jsonPath("$.roles", contains("CLIENTE")))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        List<String> storedRoles = jdbcTemplate.queryForList(
                "SELECT r.role FROM user_roles r JOIN users u ON u.id = r.user_id WHERE u.email = ?",
                String.class, "persona@example.test");
        assertThat(storedRoles).containsExactly("CLIENTE");
    }

    @Test
    void correoDuplicadoTrasNormalizarDevuelve409Contractual() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("persona@example.test", "contraseña")))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("  PERSONA@example.TEST ", "otraContraseña")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"))
                .andExpect(jsonPath("$.message")
                        .value("Ya existe una cuenta registrada con ese correo electrónico."))
                .andExpect(jsonPath("$.correlationId").value(matchesPattern(UUID_PATTERN)));

        assertThat(userRepository.count()).isEqualTo(1);
    }

    /**
     * Un duplicado que supera la verificación previa (dos registros simultáneos) lo detecta la restricción única de
     * {@code users.email} al guardar, y se responde con el 409 contractual.
     */
    @Test
    void correoDuplicadoQueSuperaLaVerificacionPreviaDevuelve409PorLaRestriccionUnica() throws Exception {
        register("persona@example.test").andExpect(status().isCreated());
        doReturn(false).when(userRepository).existsByEmail(anyString());

        register("persona@example.test")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"))
                .andExpect(jsonPath("$.message")
                        .value("Ya existe una cuenta registrada con ese correo electrónico."));

        verify(userRepository, times(2)).saveAndFlush(any());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isEqualTo(1);
    }

    /**
     * Otra violación de integridad (aquí, una restricción temporal sobre el rol) no se informa como correo duplicado,
     * y el usuario no queda guardado sin su rol. La restricción se elimina aunque la prueba falle.
     */
    @Test
    void otraViolacionDeIntegridadNoSeInformaComoCorreoDuplicadoNiDejaUsuarioSinRol() {
        jdbcTemplate.execute(
                "ALTER TABLE user_roles ADD CONSTRAINT test_rechaza_rol_cliente CHECK (role <> 'CLIENTE')");
        try {
            assertThatThrownBy(() -> register("persona@example.test"))
                    .as("sin manejador contractual: la excepción sale de MockMvc, no un 409")
                    .hasCauseInstanceOf(DataIntegrityViolationException.class)
                    .rootCause().hasMessageContaining("test_rechaza_rol_cliente");

            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isZero();
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_roles", Integer.class)).isZero();
        } finally {
            jdbcTemplate.execute("ALTER TABLE user_roles DROP CONSTRAINT IF EXISTS test_rechaza_rol_cliente");
        }
    }

    private ResultActions register(String email) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(email, "contraseña")));
    }

    private static String body(String email, String password) {
        return """
                {"email": "%s", "password": "%s"}
                """.formatted(email, password);
    }
}
