package com.ticketera.recomendaciones.security;

import com.ticketera.recomendaciones.config.SecurityConfig;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.KeyPair;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = JwtSecurityTest.TestApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("jwt-security-test")
@ExtendWith(OutputCaptureExtension.class)
class JwtSecurityTest {
    private static final KeyPair KEY = TestKeys.generate("RSA", 2048);
    private static final KeyPair OTHER_KEY = TestKeys.generate("RSA", 2048);
    private static final String PATH = "/api/v1/recommendations";

    @Autowired private MockMvc mvc;
    @Value("${server.port}") private int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("jwt.public-key", () -> TestKeys.pem(KEY));
        registry.add("recommendations.http.sales.base-url", () -> "http://localhost:8083");
        registry.add("recommendations.http.events.base-url", () -> "http://localhost:8082");
        registry.add("service.token", () -> "token-de-prueba");
    }

    @Test
    void autenticaClienteDesdeSubSinUsarClientIdDeLaSolicitudNiCrearSesion(CapturedOutput output)
            throws Exception {
        String token = token("client-real", List.of("EVENT_OWNER", "CLIENTE"),
                Date.from(Instant.now().plusSeconds(120)));
        MvcResult result = mvc.perform(get(PATH).param("clientId", "otro-cliente")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().string("client-real"))
                .andReturn();
        assertThat(result.getRequest().getSession(false)).isNull();
        assertThat(result.getResponse().getHeader("Set-Cookie")).isNull();
        assertThat(port).isEqualTo(8085);
        assertThat(output.getAll()).doesNotContain(token);
        assertThat(output.getAll())
                .doesNotContain(Base64.getEncoder().encodeToString(KEY.getPublic().getEncoded()).substring(0, 32));
        assertThat(output.getAll()).doesNotContain("Using generated security password");
    }

    @Test
    void jwtAusenteMalformadoVencidoOSinClaimsValidosResponde401(CapturedOutput output) throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        String marker = "jwt-invalido-no-registrar";
        mvc.perform(get(PATH).header("Authorization", "Bearer " + marker))
                .andExpect(status().isUnauthorized());

        Date future = Date.from(Instant.now().plusSeconds(120));
        Date past = Date.from(Instant.now().minusSeconds(1));
        List<String> invalid = List.of(
                token("client", List.of("CLIENTE"), past),
                token("client", List.of("CLIENTE"), null),
                token(null, List.of("CLIENTE"), future),
                token(" ", List.of("CLIENTE"), future),
                token("client", null, future),
                token("client", List.of(), future),
                token("client", "CLIENTE", future),
                token("client", List.of("UNKNOWN"), future),
                token("client", List.of("CLIENTE", "CLIENTE"), future),
                token("client", Arrays.asList("CLIENTE", null), future),
                token("client", List.of("CLIENTE", 1), future),
                Jwts.builder().subject("client").claim("roles", List.of("CLIENTE")).expiration(future)
                        .signWith(OTHER_KEY.getPrivate(), Jwts.SIG.RS256).compact(),
                Jwts.builder().subject("client").claim("roles", List.of("CLIENTE")).expiration(future)
                        .signWith(KEY.getPrivate(), Jwts.SIG.RS384).compact());
        for (String value : invalid) {
            mvc.perform(get(PATH).header("Authorization", "Bearer " + value))
                    .andExpect(status().isUnauthorized());
        }
        assertThat(output.getAll()).doesNotContain(marker);
        assertThat(output.getAll()).doesNotContain(TestKeys.pem(KEY));
    }

    @Test
    void jwtValidoSinClienteResponde403() throws Exception {
        Date future = Date.from(Instant.now().plusSeconds(120));
        for (String role : List.of("EVENT_OWNER", "ADMINISTRADOR")) {
            mvc.perform(get(PATH).header("Authorization", "Bearer " + token("client", List.of(role), future)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void sesionNoAutenticaYJwtNoAmpliaElAlcanceDeLaRuta() throws Exception {
        MockHttpSession session = new MockHttpSession();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken("otro", null, List.of()));
        session.setAttribute("SPRING_SECURITY_CONTEXT", context);
        mvc.perform(get(PATH).session(session)).andExpect(status().isUnauthorized());

        String token = token("client", List.of("CLIENTE"), Date.from(Instant.now().plusSeconds(120)));
        mvc.perform(get("/api/v1/otra-ruta").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    private String token(String subject, Object roles, Date expiration) {
        return Jwts.builder().subject(subject).claim("roles", roles).expiration(expiration)
                .signWith(KEY.getPrivate(), Jwts.SIG.RS256).compact();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = UserDetailsServiceAutoConfiguration.class)
    @Profile("jwt-security-test")
    @Import({SecurityConfig.class, JwtPublicKeyConfig.class, TestEndpoints.class})
    static class TestApplication {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestEndpoints {
        @Bean TestController testController() {
            return new TestController();
        }
    }

    @RestController
    static class TestController {
        @GetMapping("/api/v1/recommendations")
        String authenticatedSubject(HttpServletRequest request) {
            return request.getUserPrincipal().getName();
        }
    }
}
