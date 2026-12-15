package com.ticketera.recomendaciones.events;

import com.sun.net.httpserver.HttpServer;
import com.ticketera.recomendaciones.config.EventCatalogConfig;
import com.ticketera.recomendaciones.config.EventCategoriesConfig;
import com.ticketera.recomendaciones.config.SalesHistoryConfig;
import com.ticketera.recomendaciones.sales.SalesHistorySettings;
import com.ticketera.recomendaciones.service.RecommendationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventCatalogIntegrationTest {
    private HttpServer server;
    private String baseUrl;
    private final Map<Integer, String> pages = new ConcurrentHashMap<>();
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> serviceToken = new AtomicReference<>();
    private final AtomicInteger categoryCalls = new AtomicInteger();
    private volatile int historyStatus = 200;
    private volatile int categoryStatus = 200;
    private volatile int catalogStatus = 200;
    private volatile String history = "{\"eventIds\":[\"purchased\"]}";
    private volatile CountDownLatch waitForCatalog;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/internal/clients/", exchange -> {
            byte[] body = history.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            try {
                exchange.sendResponseHeaders(historyStatus, body.length);
                exchange.getResponseBody().write(body);
            } finally {
                exchange.close();
            }
        });
        server.createContext("/api/v1/internal/events/categories", exchange -> {
            categoryCalls.incrementAndGet();
            byte[] body = "{\"categories\":[{\"eventId\":\"purchased\",\"categoryId\":\"MUSICA\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            try {
                exchange.sendResponseHeaders(categoryStatus, body.length);
                exchange.getResponseBody().write(body);
            } finally {
                exchange.close();
            }
        });
        server.createContext("/api/v1/events", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            queries.add(query);
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            serviceToken.set(exchange.getRequestHeaders().getFirst("X-Service-Token"));
            int page = Integer.parseInt(query.split("&")[0].split("=")[1]);
            CountDownLatch wait = waitForCatalog;
            if (wait != null) {
                try {
                    wait.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    exchange.close();
                    return;
                }
            }
            byte[] body = pages.getOrDefault(page, page(page, 0, "")).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            try {
                exchange.sendResponseHeaders(catalogStatus, body.length);
                exchange.getResponseBody().write(body);
            } finally {
                exchange.close();
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "cliente", "jwt-no-reenviar", List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))));
    }

    @AfterEach
    void stop() {
        if (waitForCatalog != null) {
            waitForCatalog.countDown();
        }
        server.stop(0);
        SecurityContextHolder.clearContext();
    }

    private ApplicationContextRunner context() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(TestConfiguration.class)
                .withPropertyValues("recommendations.http.sales.base-url=" + baseUrl,
                        "recommendations.http.events.base-url=" + baseUrl,
                        "service.token=token-test");
    }

    @Test
    void recorrePaginasDeduplicaYConservaOrdenSinEnviarCredenciales() {
        pages.put(1, page(1, 3, event("z") + "," + event("a")));
        pages.put(2, page(2, 2, event("a") + "," + event("m")));
        context().withPropertyValues("RECOMMENDATIONS_CATALOG_PAGE_SIZE=2").run(context -> {
            var sources = context.getBean(RecommendationService.class).loadSources();
            assertThat(sources.history()).isPresent();
            assertThat(sources.historyFailure()).isEmpty();
            assertThat(sources.events()).extracting(CatalogEvent::eventId).containsExactly("z", "a", "m");
            assertThat(sources.events().getFirst().description()).isEqualTo("Descripción");
            assertThat(queries).containsExactly("page=1&size=2", "page=2&size=2");
            assertThat(authorization.get()).isNull();
            assertThat(serviceToken.get()).isNull();
        });
    }

    @Test
    void aceptaCatalogoVacio() {
        pages.put(1, page(1, 0, ""));
        context().run(context -> {
            assertThat(context.getBean(EventCatalogClient.class).fetchAll()).isEmpty();
            assertThat(queries).containsExactly("page=1&size=20");
        });
    }

    @Test
    void seleccionPersonalizadaUtilizaLasTresFuentesExistentes() {
        String future = OffsetDateTime.now().plusDays(1).toString();
        pages.put(1, page(1, 1, event("purchased") + "," + event("candidate")
                .replace("2030-01-01T10:00:00Z", future)));
        context().run(context -> {
            var result = context.getBean(RecommendationService.class).personalized(5);
            assertThat(result.orElseThrow()).extracting(CatalogEvent::eventId).containsExactly("candidate");
            assertThat(categoryCalls.get()).isEqualTo(1);
            assertThat(queries).containsExactly("page=1&size=20");
        });
    }

    @Test
    void fallbackDistingueHistorialVacioInvalidoYFalloDelBatch() {
        String future = OffsetDateTime.now().plusDays(1).toString();
        pages.put(1, page(1, 1, (event("purchased") + "," + event("candidate"))
                .replace("2030-01-01T10:00:00Z", future)));
        context().run(context -> {
            RecommendationService service = context.getBean(RecommendationService.class);
            history = "{\"eventIds\":[]}";
            var emptyHistory = service.fallback(5);
            assertThat(emptyHistory.historyAvailable()).isTrue();
            assertThat(emptyHistory.events()).extracting(CatalogEvent::eventId)
                    .containsExactly("candidate", "purchased");
            assertThat(categoryCalls.get()).isZero();

            history = "{\"eventIds\":[\"purchased\",null]}";
            var invalidHistory = service.fallback(5);
            assertThat(invalidHistory.historyAvailable()).isFalse();
            assertThat(invalidHistory.events()).extracting(CatalogEvent::eventId)
                    .containsExactly("candidate", "purchased");
            assertThat(categoryCalls.get()).isZero();

            history = "{\"eventIds\":[\"purchased\"]}";
            categoryStatus = 403;
            var failedBatch = service.fallback(5);
            assertThat(failedBatch.historyAvailable()).isTrue();
            assertThat(failedBatch.events()).extracting(CatalogEvent::eventId).containsExactly("candidate");
            assertThat(categoryCalls.get()).isEqualTo(1);
        });
    }

    @Test
    void rechazaPageSizeNoPositivoYPermiteCambiarlo() {
        for (String value : List.of("0", "-1")) {
            context().withPropertyValues("recommendations.catalog.page-size=" + value)
                    .run(context -> assertThat(context).hasFailed());
        }
        context().withPropertyValues("recommendations.catalog.page-size=1").run(context -> {
            assertThat(context).hasNotFailed();
            context.getBean(EventCatalogClient.class).fetchAll();
            assertThat(queries).containsExactly("page=1&size=1");
        });
    }

    @Test
    void rechazaPayloadInvalidoComo502() {
        List<String> invalid = new ArrayList<>(List.of("", "{", "{}", "{\"content\":[]}",
                page(1, -1, ""), page(2, 1, ""),
                "{\"content\":{},\"page\":1,\"size\":20,\"totalElements\":0,\"totalPages\":0}",
                page(1, 1, "{}"),
                page(1, 1, event("z").replace("\"eventId\":\"z\"", "\"eventId\":null")),
                page(1, 1, event("z").replace("2030-01-01T10:00:00Z", "fecha-invalida")),
                page(1, 1, event("z").replace("\"participants\":[\"Artista\"]", "\"participants\":[null]")),
                page(1, 0, "") + " {}"));
        context().run(context -> {
            EventCatalogClient client = context.getBean(EventCatalogClient.class);
            for (String payload : invalid) {
                pages.put(1, payload);
                assertStatus(client::fetchAll, 502);
            }
        });
    }

    @Test
    void clasificaHttpDeCatalogo() {
        context().run(context -> {
            EventCatalogClient client = context.getBean(EventCatalogClient.class);
            for (int code : List.of(302, 400, 401, 403, 404)) {
                catalogStatus = code;
                assertStatus(client::fetchAll, 502);
            }
            for (int code : List.of(500, 503)) {
                catalogStatus = code;
                assertStatus(client::fetchAll, 503);
            }
        });
    }

    @Test
    void fallaAntePayloadInvalidoEnPaginaPosterior() {
        pages.put(1, page(1, 2, event("a")));
        pages.put(2, "{");
        context().run(context -> {
            assertStatus(context.getBean(EventCatalogClient.class)::fetchAll, 502);
            assertThat(queries).containsExactly("page=1&size=20", "page=2&size=20");
        });
    }

    @Test
    void errorDeCatalogoPrevaleceAunqueVentasOBatchFallen() {
        context().run(context -> {
            RecommendationService service = context.getBean(RecommendationService.class);
            for (int code : List.of(400, 500)) {
                catalogStatus = code;
                historyStatus = 500;
                int previousCalls = categoryCalls.get();
                assertStatus(service::loadSources, code == 500 ? 503 : 502);
                assertThat(categoryCalls.get()).isEqualTo(previousCalls);
                historyStatus = 200;
                categoryStatus = 403;
                assertStatus(service::loadSources, code == 500 ? 503 : 502);
            }
            assertThat(categoryCalls.get()).isEqualTo(2);
            catalogStatus = 200;
            pages.put(1, "{");
            historyStatus = 500;
            assertStatus(service::loadSources, 502);
            historyStatus = 200;
            assertStatus(service::loadSources, 502);
            assertThat(categoryCalls.get()).isEqualTo(3);
        });
    }

    @Test
    void conservaResultadoDeFuentesSiCatalogoEsValido() {
        pages.put(1, page(1, 0, ""));
        context().run(context -> {
            RecommendationService service = context.getBean(RecommendationService.class);
            historyStatus = 500;
            var failedHistory = service.loadSources();
            assertThat(failedHistory.history()).isEmpty();
            assertThat(failedHistory.historyFailure()).isPresent();
            assertThat(failedHistory.events()).isEmpty();
            historyStatus = 200;
            categoryStatus = 403;
            var failedBatch = service.loadSources();
            assertThat(failedBatch.history()).isPresent();
            assertThat(failedBatch.history().orElseThrow().resolution().status())
                    .isEqualTo(CategoryResolution.Status.AUTH_ERROR);
            assertThat(failedBatch.historyFailure()).isEmpty();
        });
    }

    @Test
    void timeoutDeCatalogoProduce503InclusoSiVentasFalla() {
        historyStatus = 500;
        waitForCatalog = new CountDownLatch(1);
        context().withPropertyValues("RECOMMENDATIONS_HTTP_EVENTS_READ_TIMEOUT=100ms")
                .run(context -> assertStatus(context.getBean(RecommendationService.class)::loadSources, 503));
    }

    @Test
    void timeoutDeCatalogoProduce503InclusoSiBatchFalla() {
        categoryStatus = 403;
        waitForCatalog = new CountDownLatch(1);
        context().withPropertyValues("RECOMMENDATIONS_HTTP_EVENTS_READ_TIMEOUT=100ms")
                .run(context -> {
                    assertStatus(context.getBean(RecommendationService.class)::loadSources, 503);
                    assertThat(categoryCalls.get()).isEqualTo(1);
                });
    }

    @Test
    void conexionRechazadaProduce503() throws Exception {
        HttpServer unavailable = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = unavailable.getAddress().getPort();
        unavailable.start();
        unavailable.stop(0);
        historyStatus = 500;
        context().withPropertyValues("recommendations.http.events.base-url=http://127.0.0.1:" + port).run(context -> {
            assertStatus(context.getBean(EventCatalogClient.class)::fetchAll, 503);
            assertStatus(context.getBean(RecommendationService.class)::loadSources, 503);
        });
    }

    private void assertStatus(Runnable action, int expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(expected));
    }

    private String page(int page, int totalPages, String content) {
        return "{\"content\":[" + content + "],\"page\":" + page
                + ",\"size\":20,\"totalElements\":2,\"totalPages\":" + totalPages + "}";
    }

    private String event(String id) {
        return "{\"eventId\":\"" + id + "\",\"name\":\"Evento\",\"description\":\"Descripción\","
                + "\"type\":\"CONCIERTO\",\"categoryId\":\"MUSICA\",\"participants\":[\"Artista\"],"
                + "\"startsAt\":\"2030-01-01T10:00:00Z\",\"location\":\"Salta\",\"status\":\"PUBLICADO\"}";
    }

    @Configuration(proxyBeanMethods = false)
    @Import({SalesHistoryConfig.class, SalesHistorySettings.class, EventCategoriesConfig.class,
            EventCatalogConfig.class, RecommendationService.class})
    static class TestConfiguration {
    }
}
