package com.ticketera.eventos.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.config.EventApiSecurityConfiguration;
import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.domain.EventParticipant;
import com.ticketera.eventos.domain.Participant;
import com.ticketera.eventos.persistence.EventParticipantRepository;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.persistence.ParticipantRepository;
import com.ticketera.eventos.service.EventService;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(classes = PublicCatalogIntegrationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PublicCatalogIntegrationTest {
    private static final String SERVICE_TOKEN = "test-service-token-2-1";
    private static KeyPair keyPair;

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded());
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("jwt.public-key", () -> publicKey);
        registry.add("service.token", () -> SERVICE_TOKEN);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan("com.ticketera.eventos.domain")
    @EnableJpaRepositories("com.ticketera.eventos.persistence")
    @Import({EventApiSecurityConfiguration.class, JwtTokenProvider.class, EventService.class,
            EventController.class, InternalEventController.class})
    static class TestApplication {
    }

    @Autowired
    EventRepository events;
    @Autowired
    ParticipantRepository participants;
    @Autowired
    EventParticipantRepository eventParticipants;
    @Autowired
    ObjectMapper objectMapper;
    @LocalServerPort
    int port;

    @Test
    void publicCatalogMapsRequiredFieldsAndOrdersAcrossOneBasedPages() {
        OffsetDateTime firstStart = OffsetDateTime.now().plusDays(10).withNano(0);
        Event first = event("evt-first", firstStart, "PUBLICADO");
        Event second = event("evt-second", firstStart.plusDays(1), "PUBLICADO");
        events.save(event("evt-draft", firstStart.minusDays(1), "BORRADOR"));
        events.save(event("evt-past", firstStart.minusDays(20), "PUBLICADO"));
        events.save(first);
        events.save(second);
        Participant participant = participants.save(new Participant("Artista"));
        eventParticipants.save(new EventParticipant(first.getEventId(), participant));

        RestClient client = RestClient.create("http://localhost:" + port);
        JsonNode pageOne = client.get().uri("/api/v1/events?page=1&size=1")
                .retrieve().body(JsonNode.class);
        JsonNode pageTwo = client.get().uri("/api/v1/events?page=2&size=1")
                .retrieve().body(JsonNode.class);

        assertEquals(1, pageOne.path("page").asInt());
        assertEquals(1, pageOne.path("size").asInt());
        assertEquals(2, pageOne.path("totalElements").asInt());
        assertEquals(2, pageOne.path("totalPages").asInt());
        JsonNode item = pageOne.path("content").get(0);
        assertEquals("evt-first", item.path("eventId").asText());
        assertEquals("Evento evt-first", item.path("name").asText());
        assertEquals("Descripción evt-first", item.path("description").asText());
        assertEquals("CONCIERTO", item.path("type").asText());
        assertEquals("MUSICA", item.path("categoryId").asText());
        assertEquals("Artista", item.path("participants").get(0).asText());
        assertEquals(firstStart.toInstant(), OffsetDateTime.parse(item.path("startsAt").asText()).toInstant());
        assertEquals("Salta", item.path("location").asText());
        assertEquals(2, pageTwo.path("page").asInt());
        assertEquals("evt-second", pageTwo.path("content").get(0).path("eventId").asText());
    }

    @Test
    void categoriesResolveHistoricalEventsAndOmitMissingIds() throws Exception {
        events.save(event("historical-draft", OffsetDateTime.now().minusDays(20), "BORRADOR"));
        Event finished = event("historical-finished", OffsetDateTime.now().minusDays(10), "FINALIZADO");
        finished.setCategoryId("DEPORTES");
        events.save(finished);

        HttpResponse<String> response = categories(
                "{\"eventIds\":[\"historical-draft\",\"missing\",\"historical-finished\"]}",
                SERVICE_TOKEN, null);
        assertEquals(200, response.statusCode());
        JsonNode categories = objectMapper.readTree(response.body()).path("categories");
        assertEquals(2, categories.size());
        assertTrue(categories.toString().contains(
                "{\"eventId\":\"historical-draft\",\"categoryId\":\"MUSICA\"}"));
        assertTrue(categories.toString().contains(
                "{\"eventId\":\"historical-finished\",\"categoryId\":\"DEPORTES\"}"));

        String twenty = IntStream.range(0, 20).mapToObj(i -> "\"missing-" + i + "\"")
                .reduce((a, b) -> a + "," + b).orElseThrow();
        HttpResponse<String> boundary = categories("{\"eventIds\":[" + twenty + "]}", SERVICE_TOKEN, null);
        assertEquals(200, boundary.statusCode());
        assertTrue(objectMapper.readTree(boundary.body()).path("categories").isEmpty());
    }

    @Test
    void categoriesRejectInvalidPayloadsWithoutChangingThem() throws Exception {
        String twentyOne = IntStream.range(0, 21).mapToObj(i -> "\"id-" + i + "\"")
                .reduce((a, b) -> a + "," + b).orElseThrow();
        for (String body : List.of("", "{", "null", "[]", "{}", "{\"eventIds\":null}",
                "{\"eventIds\":\"id\"}", "{\"eventIds\":[]}", "{\"eventIds\":[null]}",
                "{\"eventIds\":[\"\"]}", "{\"eventIds\":[1]}", "{\"eventIds\":[\"id\",\"id\"]}",
                "{\"eventIds\":[" + twentyOne + "]}", "{\"eventIds\":[\"id\"]}{}")) {
            HttpResponse<String> response = categories(body, SERVICE_TOKEN, null);
            assertEquals(400, response.statusCode(), body);
            assertEquals("INVALID_REQUEST", objectMapper.readTree(response.body()).path("code").asText());
        }
    }

    @Test
    void categoriesRequireServiceTokenEvenWithValidJwtAndDoNotExposeIt(CapturedOutput output) throws Exception {
        String jwt = Jwts.builder().subject("client").claim("roles", List.of("CLIENTE"))
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS256).compact();
        String body = "{\"eventIds\":[\"missing\"]}";
        for (String token : List.of("", "invalid-token")) {
            HttpResponse<String> response = categories(body, token, "Bearer " + jwt);
            assertEquals(401, response.statusCode());
            assertEquals("UNAUTHORIZED", objectMapper.readTree(response.body()).path("code").asText());
            assertFalse(response.body().contains(SERVICE_TOKEN));
        }
        assertEquals(401, categories(body, null, "Bearer " + jwt).statusCode());
        assertEquals(401, categories("{", null, null).statusCode());
        assertEquals(200, categories(body, SERVICE_TOKEN, null).statusCode());
        assertFalse(output.getAll().contains(SERVICE_TOKEN));

        HttpResponse<String> existence = HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/internal/events/missing/existence"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, existence.statusCode());
    }

    private HttpResponse<String> categories(String body, String serviceToken, String authorization) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/internal/events/categories"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (serviceToken != null) {
            request.header("X-Service-Token", serviceToken);
        }
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Event event(String id, OffsetDateTime startsAt, String status) {
        Event event = new Event(id, "Evento " + id, "Descripción " + id,
                "CONCIERTO", "MUSICA", "Salta", startsAt, "owner");
        event.setStatus(status);
        return event;
    }
}
