package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import org.apache.catalina.Container;
import org.apache.catalina.Valve;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.valves.StuckThreadDetectionValve;
import org.apache.coyote.AbstractProtocol;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1, etapa 2c.4, puntos 1 y 2, con la configuración vigente y un servidor Tomcat real (puerto aleatorio).
 * Punto 1: valores efectivos del conector ({@code connectionTimeout}, {@code keepAliveTimeout}, {@code maxThreads},
 * {@code acceptCount}) y ausencia de un límite de procesamiento ({@link StuckThreadDetectionValve}). Punto 2a: un
 * cliente envía las cabeceras de {@code POST /api/v1/auth/login} y solo parte del cuerpo; la ventana entre INICIADA y
 * CIERRE (outbox) queda abierta hasta que vence la espera de lectura de Tomcat. {@link TomcatTimeoutsLimitedTest}
 * repite los casos con {@code server.tomcat.connection-timeout} activado solo en la prueba y agrega el goteo (2b).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"audit.relay.enabled=false", "audit.ack.listener.enabled=false"})
@DirtiesContext
class TomcatTimeoutsCurrentConfigTest extends AbstractIntegrationTest {

    static final String PATH = "/api/v1/auth/login";
    static final long SLACK_MILLIS = 3_000;

    /** Fila de la outbox de la solicitud lenta, con el momento (monotónico) en que la prueba la vio. */
    record Seen(String correlationId, JsonNode event, long seenNanos) {
    }

    @LocalServerPort
    int port;

    @Autowired
    ServletWebServerApplicationContext context;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    ObjectMapper objectMapper;

    @BeforeEach
    void clearOutbox() {
        jdbcTemplate.update("DELETE FROM audit_outbox");
    }

    @AfterEach
    void clearOutboxAfter() {
        jdbcTemplate.update("DELETE FROM audit_outbox");
    }

    /** Valores esperados: los vigentes (Tomcat y Spring Boot, sin {@code server.tomcat.*} configurado). */
    int expectedConnectionTimeoutMillis() {
        return 60_000;
    }

    String scenario() {
        return "configuración vigente";
    }

    String effectiveValues() {
        return "connectionTimeout 60 s (por defecto de Tomcat, no configurado)";
    }

    String classification() {
        return "límite por defecto verificado (no configurado), por inactividad de lectura";
    }

    @Test
    void puntoUnoValoresEfectivosDelConector() {
        Tomcat tomcat = ((TomcatWebServer) context.getWebServer()).getTomcat();
        Connector connector = tomcat.getConnector();
        AbstractProtocol<?> protocol = (AbstractProtocol<?>) connector.getProtocolHandler();
        List<String> stuckValves = stuckThreadValves(tomcat);

        assertThat(connector.getLocalPort()).as("conector del servidor de la prueba").isEqualTo(port);
        assertThat(protocol.getConnectionTimeout()).isEqualTo(expectedConnectionTimeoutMillis());
        assertThat(protocol.getKeepAliveTimeout()).as("sin valor propio, sigue a connectionTimeout")
                .isEqualTo(expectedConnectionTimeoutMillis());
        assertThat(protocol.getMaxThreads()).isEqualTo(200);
        assertThat(protocol.getAcceptCount()).isEqualTo(100);
        assertThat(stuckValves).as("sin límite de procesamiento por solicitud").isEmpty();
        RequestBudgetSupport.report("conector Tomcat, " + scenario(), effectiveValues(),
                "connectionTimeout " + protocol.getConnectionTimeout() + " ms, keepAliveTimeout "
                        + protocol.getKeepAliveTimeout() + " ms, maxThreads " + protocol.getMaxThreads()
                        + ", acceptCount " + protocol.getAcceptCount() + ", " + protocol.getName()
                        + ", StuckThreadDetectionValve: ninguna",
                "valor efectivo verificado; sin límite de procesamiento configurado");
    }

    @Test
    @Timeout(120)
    void puntoDosACuerpoIncompletoLaVentanaDuraHastaQueVenceLaLecturaDeTomcat() throws Exception {
        long limit = expectedConnectionTimeoutMillis();
        try (SlowHttpClient client = new SlowHttpClient(port)) {
            long headersSent = System.nanoTime();
            client.sendHeaders("POST", PATH, 200);
            client.send("{\"email\":\"lento@example.test\",\"pass");
            long lastByte = System.nanoTime();

            Seen started = await(AuditEvents.STARTED, Duration.ofSeconds(10));
            assertThat(find(AuditEvents.CLOSED)).as("sin CIERRE mientras falta el cuerpo").isEmpty();
            Seen closed = await(AuditEvents.CLOSED, Duration.ofMillis(limit + 10_000));
            long windowMillis = millis(closed.seenNanos() - lastByte);
            SlowHttpClient.Response response = client.awaitResponse(Duration.ofSeconds(10));

            assertThat(closed.correlationId()).as("INICIADA y CIERRE de la misma solicitud")
                    .isEqualTo(started.correlationId());
            assertThat(started.event().get("path").asText()).isEqualTo(PATH);
            assertThat(windowMillis).as("CIERRE al vencer la espera de lectura")
                    .isBetween(limit - 100, limit + SLACK_MILLIS);
            RequestBudgetSupport.report("cuerpo incompleto en " + PATH + ", " + scenario(), effectiveValues(),
                    "INICIADA vista " + millis(started.seenNanos() - headersSent) + " ms después de las cabeceras; "
                            + "CIERRE " + windowMillis + " ms después del último byte (httpStatus "
                            + closed.event().get("httpStatus").asInt() + ", durationMs "
                            + closed.event().get("durationMs").asLong() + "); cliente: " + response.outcome(),
                    classification());
        }
    }

    Seen await(String eventType, Duration max) throws Exception {
        long deadline = System.nanoTime() + max.toNanos();
        while (System.nanoTime() < deadline) {
            Optional<Seen> found = find(eventType);
            if (found.isPresent()) {
                return found.get();
            }
            Thread.sleep(20);
        }
        throw new AssertionError("no apareció " + eventType + " en la outbox dentro de " + max);
    }

    Optional<Seen> find(String eventType) throws Exception {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT correlation_id, event_payload FROM audit_outbox WHERE event_type = ?", eventType);
        assertThat(rows).as("una sola solicitud en la outbox").hasSizeLessThanOrEqualTo(1);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        long now = System.nanoTime();
        return Optional.of(new Seen((String) rows.get(0).get("correlation_id"),
                objectMapper.readTree(rows.get(0).get("event_payload").toString()), now));
    }

    static long millis(long nanos) {
        return nanos / 1_000_000;
    }

    private static List<String> stuckThreadValves(Tomcat tomcat) {
        List<String> found = new ArrayList<>();
        collect(tomcat.getEngine(), found);
        return found;
    }

    private static void collect(Container container, List<String> found) {
        for (Valve valve : container.getPipeline().getValves()) {
            if (valve instanceof StuckThreadDetectionValve) {
                found.add(container.getName());
            }
        }
        for (Container child : container.findChildren()) {
            collect(child, found);
        }
    }
}
