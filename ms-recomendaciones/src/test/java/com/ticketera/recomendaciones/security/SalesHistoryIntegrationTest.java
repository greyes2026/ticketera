package com.ticketera.recomendaciones.security;

import com.sun.net.httpserver.HttpServer;
import com.ticketera.recomendaciones.config.EventCatalogConfig;
import com.ticketera.recomendaciones.config.EventCategoriesConfig;
import com.ticketera.recomendaciones.config.SalesHistoryConfig;
import com.ticketera.recomendaciones.config.SecurityConfig;
import com.ticketera.recomendaciones.sales.SalesHistoryClient;
import com.ticketera.recomendaciones.sales.SalesHistoryException;
import com.ticketera.recomendaciones.sales.SalesHistorySettings;
import com.ticketera.recomendaciones.service.RecommendationService;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = SalesHistoryIntegrationTest.TestApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("sales-history-test")
@ExtendWith(OutputCaptureExtension.class)
class SalesHistoryIntegrationTest {
    private static final KeyPair KEY = TestKeys.generate("RSA", 2048);
    private static final String SERVICE_TOKEN = "token-interno-test";
    private static final AtomicReference<String> PATH = new AtomicReference<>();
    private static final AtomicReference<String> QUERY = new AtomicReference<>();
    private static final AtomicReference<String> TOKEN = new AtomicReference<>();
    private static final AtomicReference<String> AUTHORIZATION = new AtomicReference<>();
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static volatile String body = "{\"eventIds\":[\"evt-1\"]}";
    private static volatile int responseStatus = 200;
    private static HttpServer server;

    @Autowired private MockMvc mvc;
    @Autowired private SalesHistoryClient client;
    @Autowired private RecommendationService service;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            CALLS.incrementAndGet();
            PATH.set(exchange.getRequestURI().getRawPath());
            QUERY.set(exchange.getRequestURI().getRawQuery());
            TOKEN.set(exchange.getRequestHeaders().getFirst("X-Service-Token"));
            AUTHORIZATION.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            try {
                exchange.sendResponseHeaders(responseStatus, bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally {
                exchange.close();
            }
        });
        server.start();
        registry.add("jwt.public-key", () -> TestKeys.pem(KEY));
        registry.add("recommendations.http.sales.base-url",
                () -> "http://127.0.0.1:" + server.getAddress().getPort());
        registry.add("recommendations.http.events.base-url",
                () -> "http://127.0.0.1:" + server.getAddress().getPort());
        registry.add("service.token", () -> SERVICE_TOKEN);
        registry.add("recommendations.sales.max-events", () -> 3);
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void consultaConSubAutenticadoYConfiguracionSinReenviarJwt(CapturedOutput output) throws Exception {
        body = "{\"eventIds\":[\"evt-2\",\"evt-1\"]}";
        responseStatus = 200;
        String jwt = jwt();

        assertThat(client).isNotNull();
        assertThat(service).isNotNull();
        mvc.perform(get("/api/v1/recommendations").param("clientId", "otro-cliente")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(content().json("[\"evt-2\",\"evt-1\"]"));
        assertThat(PATH.get()).isEqualTo("/api/v1/internal/clients/sub-autenticado/purchased-events");
        assertThat(QUERY.get()).isEqualTo("maxEvents=3");
        assertThat(TOKEN.get()).isEqualTo(SERVICE_TOKEN);
        assertThat(AUTHORIZATION.get()).isNull();
        assertThat(output.getAll()).doesNotContain(jwt, SERVICE_TOKEN);
    }

    @Test
    void historialVacioYErroresSiguenDistinguiendose() throws Exception {
        String jwt = jwt();
        body = "{\"eventIds\":[]}";
        responseStatus = 200;
        mvc.perform(get("/api/v1/recommendations").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk()).andExpect(content().json("[]"));

        int before = CALLS.get();
        body = "{\"eventIds\":[\"duplicado\",\"duplicado\"]}";
        assertThatThrownBy(() -> mvc.perform(get("/api/v1/recommendations")
                .header("Authorization", "Bearer " + jwt)))
                .rootCause().isInstanceOfSatisfying(SalesHistoryException.class,
                        error -> assertThat(error.reason()).isEqualTo(SalesHistoryException.Reason.INVALID_RESPONSE));
        responseStatus = 500;
        assertThatThrownBy(() -> mvc.perform(get("/api/v1/recommendations")
                .header("Authorization", "Bearer " + jwt)))
                .rootCause().isInstanceOfSatisfying(SalesHistoryException.class,
                        error -> assertThat(error.reason()).isEqualTo(SalesHistoryException.Reason.HTTP));
        assertThat(CALLS.get() - before).isEqualTo(2);
    }

    @Test
    void solicitudSinJwtNoConsultaVentas() throws Exception {
        int before = CALLS.get();
        mvc.perform(get("/api/v1/recommendations")).andExpect(status().isUnauthorized());
        assertThat(CALLS.get()).isEqualTo(before);
    }

    private String jwt() {
        return Jwts.builder().subject("sub-autenticado").claim("roles", List.of("CLIENTE"))
                .expiration(Date.from(Instant.now().plusSeconds(120)))
                .signWith(KEY.getPrivate(), Jwts.SIG.RS256).compact();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Profile("sales-history-test")
    @Import({SecurityConfig.class, JwtPublicKeyConfig.class, SalesHistoryConfig.class, SalesHistorySettings.class,
            EventCategoriesConfig.class, EventCatalogConfig.class, RecommendationService.class, TestEndpoint.class})
    static class TestApplication {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestEndpoint {
        @Bean
        TestController salesHistoryTestController(RecommendationService service) {
            return new TestController(service);
        }
    }

    @RestController
    static class TestController {
        private final RecommendationService service;

        TestController(RecommendationService service) {
            this.service = service;
        }

        @GetMapping("/api/v1/recommendations")
        List<String> history() {
            return service.purchasedEvents();
        }
    }
}
