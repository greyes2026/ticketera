package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.RabbitMQContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.ticketera.identidad.audit.AuditTestTopology.ACK_EXCHANGE;
import static com.ticketera.identidad.audit.AuditTestTopology.ACK_QUEUE;
import static com.ticketera.identidad.audit.AuditTestTopology.ACK_ROUTING_KEY;
import static com.ticketera.identidad.audit.AuditTestTopology.EVENTS_QUEUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tarea 4.2 en Identidad con la programación activa: una solicitud HTTP real deja INICIADA y CIERRE en la outbox,
 * el retransmisor los publica solo, el ACK simulado de Bitácora los centraliza y no se vuelven a enviar.
 */
@TestPropertySource(properties = {
        "audit.relay.enabled=true",
        "audit.relay.interval=200ms",
        "audit.ack.listener.enabled=true"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AuditRelaySchedulingTest extends AbstractIntegrationTest {

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private RabbitAdmin rabbitAdmin;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM audit_outbox");
        rabbitAdmin.purgeQueue(EVENTS_QUEUE, false);
        rabbitAdmin.purgeQueue(ACK_QUEUE, false);
    }

    @Test
    void unaSolicitudHttpSeReplicaSolaYSeCentralizaConElAck() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", "replicacion@example.test", "password", "clave-secreta-1"))))
                .andExpect(status().isCreated());

        List<Message> published = new ArrayList<>();
        await().atMost(Duration.ofSeconds(10)).until(() -> {
            Message message = rabbitTemplate.receive(EVENTS_QUEUE, 200);
            if (message != null) {
                published.add(message);
            }
            return published.size() == 2;
        });
        List<String> types = new ArrayList<>();
        String correlationId = null;
        for (Message message : published) {
            var event = objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
            types.add(event.get("eventType").asText());
            correlationId = event.get("correlationId").asText();
            assertThat(event.get("service").asText()).isEqualTo("identity");
        }
        assertThat(types).containsExactlyInAnyOrder("INICIADA", "CIERRE");
        assertThat(pendingCount()).as("confirmados por el broker pero sin ACK").isEqualTo(2);

        for (String eventType : List.of("INICIADA", "CIERRE")) {
            rabbitTemplate.send(ACK_EXCHANGE, ACK_ROUTING_KEY, MessageBuilder.withBody(objectMapper.writeValueAsBytes(
                    Map.of("service", "identity", "correlationId", correlationId, "eventType", eventType))).build());
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> pendingCount() == 0);

        Thread.sleep(1000);
        assertThat(rabbitTemplate.receive(EVENTS_QUEUE, 200)).as("centralizados: no se reenvían").isNull();
    }

    private int pendingCount() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_outbox WHERE centralized_at IS NULL", Integer.class);
        return count == null ? 0 : count;
    }
}
