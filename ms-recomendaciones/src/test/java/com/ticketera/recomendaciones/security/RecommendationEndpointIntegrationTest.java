package com.ticketera.recomendaciones.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.ticketera.recomendaciones.RecomendacionesApplication;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = RecomendacionesApplication.class)
@AutoConfigureMockMvc
class RecommendationEndpointIntegrationTest {
    private static final String PATH = "/api/v1/recommendations";
    private static final KeyPair KEY = TestKeys.generate("RSA", 2048);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger SALES_CALLS = new AtomicInteger();
    private static final AtomicInteger BATCH_CALLS = new AtomicInteger();
    private static final AtomicInteger CATALOG_CALLS = new AtomicInteger();
    private static final AtomicReference<String> SALES_PATH = new AtomicReference<>();
    private static final AtomicReference<String> SALES_AUTH = new AtomicReference<>();
    private static final AtomicReference<String> BATCH_AUTH = new AtomicReference<>();
    private static final AtomicReference<String> CATALOG_AUTH = new AtomicReference<>();
    private static final AtomicReference<String> CATALOG_TOKEN = new AtomicReference<>();
    private static volatile String history;
    private static volatile String categories;
    private static volatile String catalog;
    private static volatile int salesStatus;
    private static volatile int batchStatus;
    private static volatile int catalogStatus;
    private static HttpServer server;

    @Autowired private MockMvc mvc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/internal/clients/", exchange -> {
            SALES_CALLS.incrementAndGet();
            SALES_PATH.set(exchange.getRequestURI().getPath());
            SALES_AUTH.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, salesStatus, history);
        });
        server.createContext("/api/v1/internal/events/categories", exchange -> {
            BATCH_CALLS.incrementAndGet();
            BATCH_AUTH.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, batchStatus, categories);
        });
        server.createContext("/api/v1/events", exchange -> {
            CATALOG_CALLS.incrementAndGet();
            CATALOG_AUTH.set(exchange.getRequestHeaders().getFirst("Authorization"));
            CATALOG_TOKEN.set(exchange.getRequestHeaders().getFirst("X-Service-Token"));
            respond(exchange, catalogStatus, catalog);
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        registry.add("jwt.public-key", () -> TestKeys.pem(KEY));
        registry.add("recommendations.http.sales.base-url", () -> baseUrl);
        registry.add("recommendations.http.events.base-url", () -> baseUrl);
        registry.add("service.token", () -> "token-test");
    }

    @BeforeEach
    void resetFixtures() {
        SALES_CALLS.set(0);
        BATCH_CALLS.set(0);
        CATALOG_CALLS.set(0);
        SALES_PATH.set(null);
        SALES_AUTH.set(null);
        BATCH_AUTH.set(null);
        CATALOG_AUTH.set(null);
        CATALOG_TOKEN.set(null);
        history = "{\"eventIds\":[\"purchased\"]}";
        categories = "{\"categories\":[{\"eventId\":\"purchased\",\"categoryId\":\"MUSICA\"}]}";
        catalog = catalog(List.of());
        salesStatus = 200;
        batchStatus = 200;
        catalogStatus = 200;
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @Test
    void exigeClienteYNoConsultaDependenciasSinAutorizacion() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        for (String role : List.of("EVENT_OWNER", "ADMINISTRADOR")) {
            mvc.perform(get(PATH).header("Authorization", bearer(role))).andExpect(status().isForbidden());
        }
        assertThat(SALES_CALLS.get()).isZero();
        assertThat(BATCH_CALLS.get()).isZero();
        assertThat(CATALOG_CALLS.get()).isZero();
    }

    @Test
    void validaLimitesYUsaCincoPorDefecto() throws Exception {
        OffsetDateTime future = OffsetDateTime.now().plusDays(2);
        List<ObjectNode> events = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            events.add(event("evt-" + String.format("%02d", i), "MUSICA", future.plusSeconds(i)));
        }
        catalog = catalog(events);
        assertThat(call(null).path("recommendations").size()).isEqualTo(5);
        assertThat(call("1").path("recommendations").size()).isEqualTo(1);
        assertThat(call("20").path("recommendations").size()).isEqualTo(20);

        int callsBeforeInvalid = SALES_CALLS.get();
        for (String invalid : List.of("0", "21", "-1", "", "abc", "1.5", "999999999999999999999")) {
            mvc.perform(get(PATH).param("limit", invalid).header("Authorization", bearer("CLIENTE")))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get(PATH).param("limit", "1", "2").header("Authorization", bearer("CLIENTE")))
                .andExpect(status().isBadRequest());
        assertThat(SALES_CALLS.get()).isEqualTo(callsBeforeInvalid);
    }

    @Test
    void personalizaConDtoExactoYUnaConsultaPorFuente() throws Exception {
        OffsetDateTime future = OffsetDateTime.now().plusDays(2);
        catalog = catalog(List.of(event("purchased", "MUSICA", future),
                event("sin-coincidencia", "TEATRO", future.plusSeconds(1)),
                event("coincidencia", "MUSICA", future.plusSeconds(2)),
                event("iniciado", "MUSICA", OffsetDateTime.now().minusDays(1))));

        JsonNode response = call(null);
        assertThat(response.path("source").asText()).isEqualTo("PERSONALIZED");
        assertThat(response.path("historyAvailable").asBoolean()).isTrue();
        assertThat(ids(response)).containsExactly("coincidencia", "sin-coincidencia");
        JsonNode recommendation = response.path("recommendations").get(0);
        assertThat(fieldNames(recommendation)).containsExactlyInAnyOrder(
                "eventId", "name", "description", "type", "participants", "startsAt", "location");
        assertThat(recommendation.path("description").asText()).isEqualTo("Descripcion");
        assertThat(recommendation.path("participants").get(0).asText()).isEqualTo("Artista");
        assertThat(SALES_PATH.get()).isEqualTo("/api/v1/internal/clients/sub-autenticado/purchased-events");
        assertThat(SALES_AUTH.get()).isNull();
        assertThat(BATCH_AUTH.get()).isNull();
        assertThat(CATALOG_AUTH.get()).isNull();
        assertThat(CATALOG_TOKEN.get()).isNull();
        assertThat(SALES_CALLS.get()).isEqualTo(1);
        assertThat(BATCH_CALLS.get()).isEqualTo(1);
        assertThat(CATALOG_CALLS.get()).isEqualTo(1);
    }

    @Test
    void fallbackDistingueHistorialVacioInvalidoYFallido() throws Exception {
        OffsetDateTime future = OffsetDateTime.now().plusDays(2);
        catalog = catalog(List.of(event("purchased", "MUSICA", future.plusSeconds(1)),
                event("otro", "TEATRO", future)));
        history = "{\"eventIds\":[]}";
        JsonNode emptyHistory = call(null);
        assertFallback(emptyHistory, true, "otro", "purchased");
        assertThat(BATCH_CALLS.get()).isZero();

        history = "{\"eventIds\":[\"purchased\",null]}";
        assertFallback(call(null), false, "otro", "purchased");
        salesStatus = 500;
        assertFallback(call(null), false, "otro", "purchased");
        assertThat(BATCH_CALLS.get()).isZero();
    }

    @Test
    void fallbackAnteBatchIncompletoFallidoOSinCoincidencias() throws Exception {
        OffsetDateTime future = OffsetDateTime.now().plusDays(2);
        catalog = catalog(List.of(event("purchased", "MUSICA", future),
                event("z", "TEATRO", future.plusSeconds(1)),
                event("a", "OTROS", future.plusSeconds(1))));
        categories = "{\"categories\":[]}";
        assertFallback(call(null), true, "a", "z");
        batchStatus = 403;
        assertFallback(call(null), true, "a", "z");
        batchStatus = 200;
        categories = "{\"categories\":[{\"eventId\":\"purchased\",\"categoryId\":\"MUSICA\"}]}";
        assertFallback(call(null), true, "a", "z");
    }

    @Test
    void catalogoVacioOYaIniciadoDevuelveListaVacia() throws Exception {
        assertFallback(call(null), true);
        catalog = catalog(List.of(event("pasado", "MUSICA", OffsetDateTime.now().minusSeconds(1))));
        assertFallback(call(null), true);
    }

    @Test
    void fallosDeCatalogoPrevalecenSobreVentasYBatch() throws Exception {
        salesStatus = 500;
        catalogStatus = 500;
        mvc.perform(get(PATH).header("Authorization", bearer("CLIENTE"))).andExpect(status().isServiceUnavailable());
        salesStatus = 200;
        batchStatus = 403;
        catalogStatus = 400;
        mvc.perform(get(PATH).header("Authorization", bearer("CLIENTE"))).andExpect(status().isBadGateway());
        catalogStatus = 200;
        catalog = "{";
        mvc.perform(get(PATH).header("Authorization", bearer("CLIENTE"))).andExpect(status().isBadGateway());
    }

    private JsonNode call(String limit) throws Exception {
        var request = get(PATH).header("Authorization", bearer("CLIENTE"));
        if (limit != null) {
            request.param("limit", limit);
        }
        return JSON.readTree(mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private static String bearer(String role) {
        return "Bearer " + Jwts.builder().subject("sub-autenticado").claim("roles", List.of(role))
                .expiration(Date.from(Instant.now().plusSeconds(120)))
                .signWith(KEY.getPrivate(), Jwts.SIG.RS256).compact();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        } finally {
            exchange.close();
        }
    }

    private static ObjectNode event(String id, String category, OffsetDateTime startsAt) {
        ObjectNode event = JSON.createObjectNode();
        event.put("eventId", id);
        event.put("name", "Evento");
        event.put("description", "Descripcion");
        event.put("type", "CONCIERTO");
        event.put("categoryId", category);
        event.putArray("participants").add("Artista");
        event.put("startsAt", startsAt.toString());
        event.put("location", "Salta");
        event.put("status", "PUBLICADO");
        return event;
    }

    private static String catalog(List<ObjectNode> events) {
        ObjectNode page = JSON.createObjectNode();
        ArrayNode content = page.putArray("content");
        events.forEach(content::add);
        page.put("page", 1);
        page.put("size", 20);
        page.put("totalElements", events.size());
        page.put("totalPages", events.isEmpty() ? 0 : 1);
        return page.toString();
    }

    private static List<String> ids(JsonNode response) {
        List<String> ids = new ArrayList<>();
        response.path("recommendations").forEach(event -> ids.add(event.path("eventId").asText()));
        return ids;
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        Iterator<String> fields = node.fieldNames();
        fields.forEachRemaining(names::add);
        return names;
    }

    private static void assertFallback(JsonNode response, boolean historyAvailable, String... ids) {
        assertThat(response.path("source").asText()).isEqualTo("FALLBACK");
        assertThat(response.path("historyAvailable").asBoolean()).isEqualTo(historyAvailable);
        assertThat(ids(response)).containsExactly(ids);
    }
}
