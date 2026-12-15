package com.ticketera.recomendaciones.sales;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SalesHistoryClientTest {
    private static final String TOKEN = "service-secret-test";
    private static final Authentication CLIENT = new UsernamePasswordAuthenticationToken(
            "cliente+1", "jwt-que-no-debe-reenviarse", List.of(new SimpleGrantedAuthority("ROLE_CLIENTE")));
    private HttpServer server;
    private URI baseUrl;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> query = new AtomicReference<>();
    private final AtomicReference<String> token = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private volatile String responseBody = "{\"eventIds\":[]}";
    private volatile int responseStatus = 200;
    private volatile CountDownLatch waitForResponse;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            path.set(exchange.getRequestURI().getRawPath());
            query.set(exchange.getRequestURI().getRawQuery());
            token.set(exchange.getRequestHeaders().getFirst("X-Service-Token"));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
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
            byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            if (responseStatus == 302) {
                exchange.getResponseHeaders().set("Location", baseUrl + "/redirect");
            }
            try {
                exchange.sendResponseHeaders(responseStatus, body.length);
                exchange.getResponseBody().write(body);
            } finally {
                exchange.close();
            }
        });
        server.start();
        baseUrl = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stopServer() {
        if (waitForResponse != null) {
            waitForResponse.countDown();
        }
        server.stop(0);
    }

    @Test
    void solicitaHistorialConSubYTokenSinReenviarJwt() {
        responseBody = "{\"eventIds\":[\"evt-2\",\"evt-1\"]}";
        assertThat(client(5, Duration.ofSeconds(1)).purchasedEvents(CLIENT))
                .containsExactly("evt-2", "evt-1");
        assertThat(path.get()).isEqualTo("/api/v1/internal/clients/cliente%2B1/purchased-events");
        assertThat(query.get()).isEqualTo("maxEvents=5");
        assertThat(token.get()).isEqualTo(TOKEN);
        assertThat(authorization.get()).isNull();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void aceptaHistorialVacioYLimiteSuperiorDeVeinte() {
        assertThat(client(20, Duration.ofSeconds(1)).purchasedEvents(CLIENT)).isEmpty();
        assertThat(query.get()).isEqualTo("maxEvents=20");
        responseBody = "{\"eventIds\":[" + IntStream.range(0, 20)
                .mapToObj(i -> "\"evt-" + i + "\"").reduce((a, b) -> a + "," + b).orElseThrow() + "]}";
        assertThat(client(1, Duration.ofSeconds(1)).purchasedEvents(CLIENT)).hasSize(20);
    }

    @Test
    void rechazaPayloadInvalidoSinCorregirNiReintentar() {
        List<String> invalid = List.of("", "null", "[]", "{}", "{\"eventIds\":null}",
                "{\"eventIds\":\"evt\"}", "{\"eventIds\":[null]}", "{\"eventIds\":[\"\"]}",
                "{\"eventIds\":[1]}", "{\"eventIds\":[\"a\",\"a\"]}", "{",
                "{\"eventIds\":[" + IntStream.range(0, 21)
                        .mapToObj(i -> "\"evt-" + i + "\"").reduce((a, b) -> a + "," + b).orElseThrow() + "]}");
        SalesHistoryClient client = client(5, Duration.ofSeconds(1));
        for (String body : invalid) {
            responseBody = body;
            assertFailure(client, SalesHistoryException.Reason.INVALID_RESPONSE);
        }
        assertThat(calls.get()).isEqualTo(invalid.size());
    }

    @Test
    void reportaErroresHttpSinExponerRespuestaNiSeguirRedirecciones() {
        SalesHistoryClient client = client(5, Duration.ofSeconds(1));
        responseBody = TOKEN;
        for (int status : List.of(302, 401, 403, 500)) {
            responseStatus = status;
            assertFailure(client, SalesHistoryException.Reason.HTTP);
        }
        assertThat(calls.get()).isEqualTo(4);
    }

    @Test
    void reportaTimeoutDeLecturaSinReintentar() {
        waitForResponse = new CountDownLatch(1);
        assertFailure(client(5, Duration.ofMillis(100)), SalesHistoryException.Reason.CONNECTION);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void reportaConexionFallida() {
        server.stop(0);
        assertFailure(client(5, Duration.ofSeconds(1)), SalesHistoryException.Reason.CONNECTION);
    }

    @Test
    void exigeAutenticacionDeClienteYTokenNoVacio() {
        SalesHistoryClient client = client(5, Duration.ofSeconds(1));
        assertThatThrownBy(() -> client.purchasedEvents(null)).isInstanceOf(IllegalArgumentException.class);
        var other = new UsernamePasswordAuthenticationToken("other", null,
                List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")));
        assertThatThrownBy(() -> client.purchasedEvents(other)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SalesHistoryClient(baseUrl, "", settings(5, Duration.ofSeconds(1))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(calls.get()).isZero();
    }

    private SalesHistoryClient client(int maxEvents, Duration timeout) {
        return new SalesHistoryClient(baseUrl, TOKEN, settings(maxEvents, timeout));
    }

    private SalesHistorySettings settings(int maxEvents, Duration timeout) {
        return new SalesHistorySettings(timeout, timeout, maxEvents);
    }

    private void assertFailure(SalesHistoryClient client, SalesHistoryException.Reason reason) {
        assertThatThrownBy(() -> client.purchasedEvents(CLIENT))
                .isInstanceOfSatisfying(SalesHistoryException.class, failure -> {
                    assertThat(failure.reason()).isEqualTo(reason);
                    assertThat(failure.toString()).doesNotContain(TOKEN, "jwt-que-no-debe-reenviarse");
                });
    }
}
