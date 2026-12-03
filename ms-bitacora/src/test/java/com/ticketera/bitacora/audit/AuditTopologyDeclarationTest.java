package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.bitacora.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.Container;
import org.testcontainers.containers.RabbitMQContainer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static com.ticketera.bitacora.audit.AuditTestTopology.ACK_EXCHANGE;
import static com.ticketera.bitacora.audit.AuditTestTopology.ACK_QUEUE;
import static com.ticketera.bitacora.audit.AuditTestTopology.ACK_ROUTING_KEY;
import static com.ticketera.bitacora.audit.AuditTestTopology.EVENTS_QUEUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Topología de auditoría declarada por Bitácora como servicio emisor (contratos-v2.md, sección 3), contra un
 * RabbitMQ vacío y sin otros servicios: la prueba no predeclara nada. Bitácora declara los recursos compartidos y
 * solo su cola de ACK; el broker confirma y enruta INICIADA a {@code audit.events}, y el evento sigue pendiente
 * hasta el ACK de aplicación simulado. El retransmisor se invoca directamente (su programación está apagada).
 */
@TestPropertySource(properties = "audit.ack.listener.enabled=true")
class AuditTopologyDeclarationTest extends AbstractIntegrationTest {

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    private static final String QUEUES_BEFORE_START;
    private static final String EXCHANGES_BEFORE_START;

    static {
        RABBIT.start();
        QUEUES_BEFORE_START = rabbitmqctl("list_queues", "name");
        EXCHANGES_BEFORE_START = rabbitmqctl("list_exchanges", "name");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AuditOutboxRelay relay;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoSpyBean
    private AuditDirectPublisher publisher;

    @Test
    void sinOtrosServiciosDeclaraLaTopologiaYElBrokerConfirmaYEnrutaIniciadaQueQuedaPendienteHastaElAck()
            throws Exception {
        assertThat(QUEUES_BEFORE_START).as("broker vacío al arrancar").isBlank();
        assertThat(EXCHANGES_BEFORE_START).doesNotContain("ticketera.");
        jdbcTemplate.update("DELETE FROM audit_outbox");

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(lines(rabbitmqctl("list_exchanges", "name", "type", "durable", "auto_delete", "internal",
                    "arguments")).stream().filter(line -> line.startsWith("ticketera.")))
                    .containsExactlyInAnyOrder(
                            "ticketera.audit\tdirect\ttrue\tfalse\tfalse\t[]",
                            "ticketera.audit.ack\tdirect\ttrue\tfalse\tfalse\t[]");
            assertThat(lines(rabbitmqctl("list_queues", "name", "durable", "auto_delete", "exclusive", "arguments")))
                    .as("solo audit.events y la cola de ACK propia, sin argumentos ni DLQ")
                    .containsExactlyInAnyOrder(
                            "audit.events\ttrue\tfalse\tfalse\t[]",
                            ACK_QUEUE + "\ttrue\tfalse\tfalse\t[]");
            assertThat(lines(rabbitmqctl("list_bindings", "source_name", "destination_name", "destination_kind",
                    "routing_key", "arguments")).stream().filter(line -> !line.startsWith("\t")))
                    .containsExactlyInAnyOrder(
                            "ticketera.audit\taudit.events\tqueue\taudit.event\t[]",
                            ACK_EXCHANGE + "\t" + ACK_QUEUE + "\tqueue\t" + ACK_ROUTING_KEY + "\t[]");
        });

        Map<String, Boolean> delivered = new ConcurrentHashMap<>();
        doAnswer(invocation -> {
            Boolean result = (Boolean) invocation.callRealMethod();
            delivered.put(invocation.getArgument(1), result);
            return result;
        }).when(publisher).publish(anyString(), anyString(), anyString());

        mockMvc.perform(get("/api/v1/admin/audit-logs")).andExpect(status().isUnauthorized());
        assertThat(pendingTypes()).containsExactlyInAnyOrder("INICIADA", "CIERRE");

        assertThat(relay.relayDue()).isEqualTo(2);
        assertThat(delivered).as("confirmado por el broker y no devuelto por falta de ruta")
                .containsEntry("INICIADA", true).containsEntry("CIERRE", true);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(lines(rabbitmqctl("list_queues",
                "name", "messages"))).contains(EVENTS_QUEUE + "\t2"));

        Map<String, JsonNode> received = new HashMap<>();
        for (int i = 1; i <= 2; i++) {
            Message message = rabbitTemplate.receive(EVENTS_QUEUE, 2000);
            assertThat(message).as("mensaje %d de audit.events", i).isNotNull();
            JsonNode event = objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
            assertThat(event.get("service").asText()).isEqualTo(AuditEvents.SERVICE);
            received.put(event.get("eventType").asText(), event);
        }
        assertThat(received).as("INICIADA y CIERRE, en cualquier orden").containsOnlyKeys("INICIADA", "CIERRE");
        String startedCorrelationId = received.get("INICIADA").get("correlationId").asText();
        String closingCorrelationId = received.get("CIERRE").get("correlationId").asText();
        assertThat(pendingTypes()).as("la confirmación del broker no centraliza")
                .containsExactlyInAnyOrder("INICIADA", "CIERRE");

        rabbitTemplate.send(ACK_EXCHANGE, ACK_ROUTING_KEY, MessageBuilder.withBody(objectMapper.writeValueAsBytes(
                Map.of("service", AuditEvents.SERVICE, "correlationId", startedCorrelationId,
                        "eventType", "INICIADA")))
                .build());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(centralizedAt(startedCorrelationId, "INICIADA"))
                    .as("la fila de INICIADA sigue existiendo y el ACK la centralizó")
                    .singleElement().isNotNull();
            assertThat(centralizedAt(closingCorrelationId, "CIERRE"))
                    .as("la fila de CIERRE sigue existiendo y pendiente sin su ACK")
                    .singleElement().isNull();
        });
    }

    /** centralized_at de las filas de la outbox con ese correlation_id y event_type (como mucho una). */
    private List<Timestamp> centralizedAt(String correlationId, String eventType) {
        return jdbcTemplate.queryForList(
                "SELECT centralized_at FROM audit_outbox WHERE correlation_id = ? AND event_type = ?",
                Timestamp.class, correlationId, eventType);
    }

    private List<String> pendingTypes() {
        return jdbcTemplate.queryForList(
                "SELECT event_type FROM audit_outbox WHERE centralized_at IS NULL", String.class);
    }

    private static List<String> lines(String output) {
        return output.lines().filter(line -> !line.isBlank()).toList();
    }

    private static String rabbitmqctl(String... arguments) {
        String[] command = Stream.concat(Stream.of("rabbitmqctl", "-q", "--no-table-headers"), Stream.of(arguments))
                .toArray(String[]::new);
        try {
            Container.ExecResult result = RABBIT.execInContainer(command);
            if (result.getExitCode() != 0) {
                throw new IllegalStateException("rabbitmqctl falló: " + result.getStderr());
            }
            return result.getStdout();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
