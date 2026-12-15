package com.ticketera.recomendaciones.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.ticketera.recomendaciones.config.EventCategoriesConfig;
import com.ticketera.recomendaciones.config.EventCatalogConfig;
import com.ticketera.recomendaciones.config.SalesHistoryConfig;
import com.ticketera.recomendaciones.sales.SalesHistoryException;
import com.ticketera.recomendaciones.sales.SalesHistorySettings;
import com.ticketera.recomendaciones.service.RecommendationService;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class EventCategoriesIntegrationTest {
    private static final String TOKEN = "token-interno-test";
    private static final String JWT = "jwt-no-reenviar";
    private HttpServer server;
    private String baseUrl;
    private volatile String history = "{\"eventIds\":[\"evt-1\",\"evt-2\"]}";
    private volatile String response = "{\"categories\":[{\"eventId\":\"evt-1\",\"categoryId\":\"MUSICA\"},"
            + "{\"eventId\":\"evt-2\",\"categoryId\":\"TEATRO\"}]}";
    private volatile int status = 200;
    private volatile CountDownLatch waitForResponse;
    private final AtomicInteger categoryCalls = new AtomicInteger();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> token = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> contentType = new AtomicReference<>();
    private final AtomicReference<String> method = new AtomicReference<>();

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/internal/clients/", exchange -> {
            byte[] bytes = history.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            try {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally {
                exchange.close();
            }
        });
        server.createContext("/api/v1/internal/events/categories", exchange -> {
            categoryCalls.incrementAndGet();
            method.set(exchange.getRequestMethod());
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            token.set(exchange.getRequestHeaders().getFirst("X-Service-Token"));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            CountDownLatch wait = waitForResponse;
            if (wait != null) {
                try {
                    wait.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    exchange.close();
                    return;
                }
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            if (status == 302) {
                exchange.getResponseHeaders().set("Location", baseUrl + "/api/v1/internal/events/categories");
            }
            try {
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally {
                exchange.close();
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "cliente", JWT, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))));
    }

    @AfterEach
    void stop() {
        if (waitForResponse != null) {
            waitForResponse.countDown();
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
                        "service.token=" + TOKEN);
    }

    @Test
    void resuelveHistorialValidoConTokenSinJwt(CapturedOutput output) {
        context().run(context -> {
            assertThat(context).hasSingleBean(EventCategoriesClient.class);
            var result = context.getBean(RecommendationService.class).historyCategories();
            assertThat(result.eventIds()).containsExactly("evt-1", "evt-2");
            assertThat(result.resolution().status()).isEqualTo(CategoryResolution.Status.COMPLETE);
            assertThat(result.resolution().categories()).containsExactlyInAnyOrderEntriesOf(
                    Map.of("evt-1", "MUSICA", "evt-2", "TEATRO"));
            assertThat(categoryCalls.get()).isEqualTo(1);
            assertThat(method.get()).isEqualTo("POST");
            assertThat(contentType.get()).startsWith("application/json");
            assertThat(token.get()).isEqualTo(TOKEN);
            assertThat(authorization.get()).isNull();
            assertThat(new ObjectMapper().readTree(requestBody.get()))
                    .isEqualTo(new ObjectMapper().readTree("{\"eventIds\":[\"evt-1\",\"evt-2\"]}"));
        });
        assertThat(output.getAll()).doesNotContain(TOKEN, JWT);
    }

    @Test
    void sinHistorialOConHistorialInvalidoNoConsultaEventos() {
        context().run(context -> {
            RecommendationService service = context.getBean(RecommendationService.class);
            history = "{\"eventIds\":[]}";
            var result = service.historyCategories();
            assertThat(result.eventIds()).isEmpty();
            assertThat(result.resolution().status()).isEqualTo(CategoryResolution.Status.NOT_REQUESTED);
            history = "{\"eventIds\":[\"duplicado\",\"duplicado\"]}";
            assertThatThrownBy(service::historyCategories).isInstanceOf(SalesHistoryException.class);
            assertThat(categoryCalls.get()).isZero();
        });
    }

    @Test
    void distingueResolucionIncompletaYPayloadInvalidoSinRetornarCategoriasParciales() {
        context().run(context -> {
            RecommendationService service = context.getBean(RecommendationService.class);
            for (String value : List.of(
                    "{\"categories\":[{\"eventId\":\"evt-1\",\"categoryId\":\"MUSICA\"}]}",
                    "{\"categories\":[{\"eventId\":\"evt-1\",\"categoryId\":null},"
                            + "{\"eventId\":\"evt-2\",\"categoryId\":\"TEATRO\"}]}",
                    "{\"categories\":[{\"eventId\":\"evt-1\",\"categoryId\":\"\"},"
                            + "{\"eventId\":\"evt-2\",\"categoryId\":\"TEATRO\"}]}")) {
                response = value;
                var result = service.historyCategories();
                assertThat(result.eventIds()).containsExactly("evt-1", "evt-2");
                assertThat(result.resolution().status()).isEqualTo(CategoryResolution.Status.INCOMPLETE);
                assertThat(result.resolution().categories()).isEmpty();
            }
            for (String value : List.of("", "{", "{}", "{\"categories\":null}", "{\"categories\":{}}",
                    "{\"categories\":[null]}", "{\"categories\":[{\"eventId\":\"\",\"categoryId\":\"A\"}]}",
                    "{\"categories\":[{\"eventId\":\"otro\",\"categoryId\":\"A\"}]}",
                    "{\"categories\":[{\"eventId\":\"evt-1\",\"categoryId\":\"A\"},"
                            + "{\"eventId\":\"evt-1\",\"categoryId\":\"B\"}]}",
                    "{\"categories\":[{\"eventId\":\"evt-1\",\"categoryId\":42}]}",
                    "{\"categories\":[]} {\"categories\":[]}")) {
                response = value;
                var result = service.historyCategories();
                assertThat(result.resolution().status()).isEqualTo(CategoryResolution.Status.INVALID_RESPONSE);
                assertThat(result.resolution().categories()).isEmpty();
            }
            assertThat(categoryCalls.get()).isEqualTo(14);
        });
    }

    @Test
    void distingueErroresHttpEnLogsYMetricasSinExponerCredenciales(CapturedOutput output) {
        context().run(context -> {
            RecommendationService service = context.getBean(RecommendationService.class);
            MeterRegistry registry = context.getBean(MeterRegistry.class);
            response = TOKEN;
            for (int code : List.of(401, 403, 400, 404, 500, 503)) {
                status = code;
                var result = service.historyCategories();
                CategoryResolution.Status expected = code == 401 || code == 403
                        ? CategoryResolution.Status.AUTH_ERROR
                        : code < 500 ? CategoryResolution.Status.CLIENT_ERROR : CategoryResolution.Status.SERVER_ERROR;
                assertThat(result.eventIds()).containsExactly("evt-1", "evt-2");
                assertThat(result.resolution().status()).isEqualTo(expected);
                assertThat(result.resolution().categories()).isEmpty();
            }
            for (String type : List.of("AUTH_ERROR", "CLIENT_ERROR", "SERVER_ERROR")) {
                assertThat(registry.get("recommendations.events.categories.http.errors")
                        .tag("type", type).counter().count()).isEqualTo(2);
            }
            assertThat(categoryCalls.get()).isEqualTo(6);
        });
        assertThat(output.getAll()).contains("AUTH_ERROR", "CLIENT_ERROR", "SERVER_ERROR")
                .doesNotContain(TOKEN, JWT);
    }

    @Test
    void noEnviaSolicitudesInvalidas() {
        context().run(context -> {
            EventCategoriesClient client = context.getBean(EventCategoriesClient.class);
            List<List<String>> invalid = new ArrayList<>();
            invalid.add(null);
            invalid.add(List.of());
            invalid.add(Arrays.asList("evt-1", null));
            invalid.add(List.of(""));
            invalid.add(List.of("a", "a"));
            invalid.add(java.util.stream.IntStream.range(0, 21).mapToObj(i -> "evt-" + i).toList());
            for (List<String> ids : invalid) {
                assertThatThrownBy(() -> client.resolve(ids)).isInstanceOf(IllegalArgumentException.class);
            }
            assertThat(categoryCalls.get()).isZero();
        });
    }

    @Test
    void noReenviaTokenEnRedirecciones() {
        status = 302;
        context().run(context -> {
            var result = context.getBean(RecommendationService.class).historyCategories();
            assertThat(result.resolution().status()).isEqualTo(CategoryResolution.Status.HTTP_ERROR);
            assertThat(categoryCalls.get()).isEqualTo(1);
        });
    }

    @Test
    void aplicaTimeoutDeLecturaIndependiente() {
        waitForResponse = new CountDownLatch(1);
        context().withPropertyValues("RECOMMENDATIONS_HTTP_EVENTS_READ_TIMEOUT=100ms",
                "RECOMMENDATIONS_HTTP_EVENTS_CONNECT_TIMEOUT=2s").run(context -> {
                    var result = context.getBean(RecommendationService.class).historyCategories();
                    assertThat(result.resolution().status()).isEqualTo(CategoryResolution.Status.CONNECTION_ERROR);
                    assertThat(result.eventIds()).containsExactly("evt-1", "evt-2");
                    assertThat(categoryCalls.get()).isEqualTo(1);
                });
    }

    @Test
    void trataConexionRechazadaComoFalloDeEventos() throws Exception {
        HttpServer unavailable = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = unavailable.getAddress().getPort();
        unavailable.start();
        unavailable.stop(0);
        context().withPropertyValues("recommendations.http.events.base-url=http://127.0.0.1:" + port)
                .run(context -> {
                    var result = context.getBean(RecommendationService.class).historyCategories();
                    assertThat(result.resolution().status()).isEqualTo(CategoryResolution.Status.CONNECTION_ERROR);
                    assertThat(result.eventIds()).containsExactly("evt-1", "evt-2");
                });
    }

    @Test
    void validaConfiguracionDeEventos() {
        context().run(context -> {
            assertThat(context.getEnvironment().getProperty("recommendations.http.events.connect-timeout"))
                    .isEqualTo("5s");
            assertThat(context.getEnvironment().getProperty("recommendations.http.events.read-timeout"))
                    .isEqualTo("5s");
        });
        context().withPropertyValues("recommendations.http.events.base-url=")
                .run(context -> assertThat(context).hasFailed());
        context().withPropertyValues("recommendations.http.events.connect-timeout=0s")
                .run(context -> assertThat(context).hasFailed());
        context().withPropertyValues("recommendations.http.events.read-timeout=-1s")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @Import({SalesHistoryConfig.class, SalesHistorySettings.class, EventCategoriesConfig.class, EventCatalogConfig.class,
            RecommendationService.class})
    static class TestConfiguration {
    }
}
