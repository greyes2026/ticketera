package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.RabbitMQContainer;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static com.ticketera.identidad.audit.AuditTestTopology.ACK_EXCHANGE;
import static com.ticketera.identidad.audit.AuditTestTopology.ACK_QUEUE;
import static com.ticketera.identidad.audit.AuditTestTopology.ACK_ROUTING_KEY;
import static com.ticketera.identidad.audit.AuditTestTopology.EVENTS_QUEUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Tarea 4.2 en Identidad, lado emisor: el retransmisor publica los pendientes con confirmación del broker, el
 * evento sigue pendiente hasta el ACK de aplicación de Bitácora y, sin ACK, se reenvía el mismo payload al vencer
 * el intervalo. El ACK de Bitácora se simula publicándolo en {@code ticketera.audit.ack}.
 * <p>El retransmisor se invoca directamente (su programación está apagada) para controlar cada ciclo; el tiempo
 * se simula moviendo {@code last_attempt_at} hacia atrás. Lote de 2 para probar el corte por tamaño.
 */
@TestPropertySource(properties = {
        "audit.ack.listener.enabled=true",
        "audit.relay.batch-size=2",
        "audit.relay.retry-after=60s",
        "audit.direct-publish.confirm-timeout=2s"})
class AuditOutboxReplicationTest extends AbstractIntegrationTest {

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
        AuditTestTopology.declare(RABBIT);
    }

    @MockitoSpyBean
    private AuditOutboxRepository repository;

    @MockitoSpyBean
    private AuditDirectPublisher publisher;

    @Autowired
    private AuditOutboxRelay relay;

    @Autowired
    private AuditOutboxWriter writer;

    @Autowired
    private AuditEvents events;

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
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        rabbitAdmin.purgeQueue(EVENTS_QUEUE, false);
        rabbitAdmin.purgeQueue(ACK_QUEUE, false);
    }

    @Test
    void laConfirmacionDelBrokerNoCentralizaElEvento() throws Exception {
        String correlationId = pending("INICIADA");

        assertThat(relay.relayDue()).isEqualTo(1);

        List<Message> published = drain();
        assertThat(published).hasSize(1);
        assertThat(body(published.get(0))).isEqualTo(row(correlationId, "INICIADA").get("event_payload"));
        assertThat(published.get(0).getMessageProperties().getReceivedDeliveryMode())
                .isEqualTo(MessageDeliveryMode.PERSISTENT);
        Map<String, Object> row = row(correlationId, "INICIADA");
        assertThat(row.get("last_attempt_at")).as("intento registrado").isNotNull();
        assertThat(row.get("centralized_at")).as("sin ACK de Bitácora sigue pendiente").isNull();

        Thread.sleep(500);
        assertThat(row(correlationId, "INICIADA").get("centralized_at")).isNull();
        assertThat(relay.relayDue()).as("no se reenvía antes del intervalo").isZero();
        assertThat(drain()).isEmpty();
    }

    @Test
    void elAckDeBitacoraCentralizaElEventoYNoSeReenvia() throws Exception {
        String correlationId = pending("CIERRE");
        relay.relayDue();
        assertThat(drain()).hasSize(1);

        sendAck(ack("identity", correlationId, "CIERRE"));

        awaitCentralized(correlationId, "CIERRE");
        backdateAttempt(correlationId, "CIERRE", Duration.ofMinutes(5));
        assertThat(relay.relayDue()).isZero();
        assertThat(drain()).isEmpty();
        assertThat(rabbitAdmin.getQueueInfo(ACK_QUEUE).getMessageCount()).as("ACK consumido").isZero();
    }

    @Test
    void sinAckSeReenviaElMismoPayloadAlVencerElIntervalo() throws Exception {
        String correlationId = pending("INICIADA");
        relay.relayDue();
        List<Message> first = drain();

        backdateAttempt(correlationId, "INICIADA", Duration.ofSeconds(59));
        assertThat(relay.relayDue()).as("todavía no venció el intervalo de 60 s").isZero();

        backdateAttempt(correlationId, "INICIADA", Duration.ofSeconds(61));
        Timestamp backdated = (Timestamp) row(correlationId, "INICIADA").get("last_attempt_at");
        assertThat(relay.relayDue()).isEqualTo(1);
        List<Message> second = drain();

        assertThat(first).hasSize(1);
        assertThat(second).hasSize(1);
        assertThat(body(second.get(0))).isEqualTo(body(first.get(0)));
        assertThat((Timestamp) row(correlationId, "INICIADA").get("last_attempt_at")).isAfter(backdated);
        assertThat(row(correlationId, "INICIADA").get("centralized_at")).isNull();

        sendAck(ack("identity", correlationId, "INICIADA"));
        awaitCentralized(correlationId, "INICIADA");
    }

    @Test
    void unAckQueLlegaEntreLaSeleccionYLaPublicacionNoSeAlteraYNoVuelveASeleccionarse() throws Exception {
        String correlationId = pending("INICIADA");
        assertThat(row(correlationId, "INICIADA").get("last_attempt_at")).isNull();
        AtomicReference<Object> centralizedDuringRace = new AtomicReference<>();
        // El relay ya seleccionó el evento (findDue) y está por publicarlo: en ese punto se aplica el ACK de un
        // envío anterior y se espera a que se persista; recién entonces sigue la publicación real.
        doAnswer(invocation -> {
            sendAck(ack("identity", correlationId, "INICIADA"));
            awaitCentralized(correlationId, "INICIADA");
            centralizedDuringRace.set(row(correlationId, "INICIADA").get("centralized_at"));
            return invocation.callRealMethod();
        }).when(publisher).publish(eq(correlationId), eq("INICIADA"), anyString());

        assertThat(relay.relayDue()).as("el relay continúa y publica la copia ya seleccionada").isEqualTo(1);

        var order = inOrder(repository, publisher);
        order.verify(repository).findDue(any(), anyInt());
        order.verify(publisher).publish(eq(correlationId), eq("INICIADA"), anyString());
        order.verify(repository).markAttempted(any(), any());
        assertThat(centralizedDuringRace.get()).isNotNull();
        Map<String, Object> afterCycle = row(correlationId, "INICIADA");
        assertThat(afterCycle.get("last_attempt_at")).as("se registra el intento").isNotNull();
        assertThat(afterCycle.get("centralized_at")).as("el intento no altera la centralización")
                .isEqualTo(centralizedDuringRace.get());
        assertThat(drain()).as("una sola copia publicada (duplicado que Bitácora deduplica)").hasSize(1);

        backdateAttempt(correlationId, "INICIADA", Duration.ofMinutes(5));
        assertThat(relay.relayDue()).as("centralizado: el siguiente ciclo no lo selecciona").isZero();
        verify(publisher, times(1)).publish(eq(correlationId), eq("INICIADA"), anyString());
        assertThat(drain()).isEmpty();
        assertThat(row(correlationId, "INICIADA").get("centralized_at")).isEqualTo(centralizedDuringRace.get());
    }

    @Test
    void unAckInvalidoDeOtroServicioODuplicadoNoCambiaElEstado() throws Exception {
        String correlationId = pending("INICIADA");
        relay.relayDue();
        drain();

        sendAck("no es JSON");
        sendAck(ack("events", correlationId, "INICIADA"));
        sendAck(ack("identity", correlationId, "OTRO"));
        sendAck("{\"service\":\"identity\",\"eventType\":\"INICIADA\"}");
        sendAck(ack("identity", UUID.randomUUID().toString(), "INICIADA"));
        sendAck(ack("identity", correlationId, "CIERRE"));

        // Solo los dos últimos son ACK válidos para Identidad; ninguno corresponde a un evento pendiente.
        verify(repository, timeout(5000).times(2)).markCentralized(anyString(), anyString(), any());
        awaitAckQueueEmpty();
        assertThat(row(correlationId, "INICIADA").get("centralized_at")).isNull();

        sendAck(ack("identity", correlationId, "INICIADA"));
        awaitCentralized(correlationId, "INICIADA");
        Object centralizedAt = row(correlationId, "INICIADA").get("centralized_at");

        sendAck(ack("identity", correlationId, "INICIADA"));
        verify(repository, timeout(5000).times(4)).markCentralized(anyString(), anyString(), any());
        assertThat(row(correlationId, "INICIADA").get("centralized_at")).as("el duplicado no cambia nada")
                .isEqualTo(centralizedAt);
    }

    @Test
    void siLaBaseFallaAlAplicarUnAckValidoNoSeReencolaYElReenvioGeneraOtroAck() throws Exception {
        String correlationId = pending("INICIADA");
        relay.relayDue();
        drain();
        doThrow(new DataAccessResourceFailureException("base no disponible (simulado)"))
                .when(repository).markCentralized(eq(correlationId), eq("INICIADA"), any());

        sendAck(ack("identity", correlationId, "INICIADA"));

        verify(repository, timeout(5000)).markCentralized(eq(correlationId), eq("INICIADA"), any());
        Thread.sleep(1500);
        verify(repository, times(1)).markCentralized(eq(correlationId), eq("INICIADA"), any());
        assertThat(rabbitAdmin.getQueueInfo(ACK_QUEUE).getMessageCount()).as("el ACK no se reencola").isZero();
        assertThat(row(correlationId, "INICIADA").get("centralized_at")).as("queda pendiente").isNull();

        doCallRealMethod().when(repository).markCentralized(anyString(), anyString(), any());
        backdateAttempt(correlationId, "INICIADA", Duration.ofSeconds(61));
        assertThat(relay.relayDue()).isEqualTo(1);
        assertThat(drain()).hasSize(1);

        sendAck(ack("identity", correlationId, "INICIADA"));
        awaitCentralized(correlationId, "INICIADA");
    }

    @Test
    void unMensajeSinRutaQuedaPendienteYSeEntregaAlRestaurarLaRuta() throws Exception {
        String correlationId = pending("CIERRE");
        rabbitAdmin.removeBinding(AuditTestTopology.eventsBinding());
        try {
            assertThat(relay.relayDue()).as("devuelto por falta de ruta: no cuenta como entregado").isZero();
        } finally {
            rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        }
        assertThat(drain()).isEmpty();
        assertThat(row(correlationId, "CIERRE").get("last_attempt_at")).isNotNull();
        assertThat(row(correlationId, "CIERRE").get("centralized_at")).isNull();

        assertThat(relay.relayDue()).as("el próximo intento espera el intervalo").isZero();
        backdateAttempt(correlationId, "CIERRE", Duration.ofSeconds(61));
        assertThat(relay.relayDue()).isEqualTo(1);
        assertThat(drain()).hasSize(1);
    }

    @Test
    @Timeout(60)
    void siElBrokerNoConfirmaElEventoQuedaPendienteYElCicloSeInterrumpe() throws Exception {
        String first = pending("INICIADA");
        String second = pending("CIERRE");
        setCreatedAt(first, "INICIADA", Duration.ofMinutes(2));
        setCreatedAt(second, "CIERRE", Duration.ofMinutes(1));
        rabbitAdmin.getQueueInfo(EVENTS_QUEUE);

        RABBIT.getDockerClient().pauseContainerCmd(RABBIT.getContainerId()).exec();
        try {
            assertThat(relay.relayDue()).isZero();
        } finally {
            RABBIT.getDockerClient().unpauseContainerCmd(RABBIT.getContainerId()).exec();
        }
        assertThat(row(first, "INICIADA").get("last_attempt_at")).as("se intentó el primero").isNotNull();
        assertThat(row(second, "CIERRE").get("last_attempt_at")).as("el ciclo se cortó antes del segundo").isNull();
        assertThat(row(first, "INICIADA").get("centralized_at")).isNull();

        backdateAttempt(first, "INICIADA", Duration.ofSeconds(61));
        assertThat(relay.relayDue()).isEqualTo(2);
        // El primer envío pudo llegar al reanudarse el broker: los duplicados los resuelve Bitácora (4.3).
        assertThat(correlationIds(drain())).contains(first, second);
        assertThat(row(first, "INICIADA").get("centralized_at")).isNull();
        assertThat(row(second, "CIERRE").get("centralized_at")).isNull();
    }

    @Test
    void unIntentoPrevioAUnReinicioSeRetomaDesdeLaBaseAlVencerElIntervalo() throws Exception {
        // Fila dejada por un proceso anterior: publicada hace 30 s, sin ACK. El estado vive en la base.
        String correlationId = pending("INICIADA");
        backdateAttempt(correlationId, "INICIADA", Duration.ofSeconds(30));

        assertThat(relay.relayDue()).isZero();
        backdateAttempt(correlationId, "INICIADA", Duration.ofSeconds(61));
        assertThat(relay.relayDue()).isEqualTo(1);
        assertThat(body(drain().get(0))).isEqualTo(row(correlationId, "INICIADA").get("event_payload"));
    }

    @Test
    void publicaDelMasAntiguoAlMasRecienteRespetandoElLote() throws Exception {
        String newest = pending("INICIADA");
        String oldest = pending("INICIADA");
        String middle = pending("INICIADA");
        setCreatedAt(oldest, "INICIADA", Duration.ofMinutes(3));
        setCreatedAt(middle, "INICIADA", Duration.ofMinutes(2));
        setCreatedAt(newest, "INICIADA", Duration.ofMinutes(1));

        assertThat(relay.relayDue()).isEqualTo(2);
        assertThat(correlationIds(drain())).containsExactly(oldest, middle);
        assertThat(relay.relayDue()).isEqualTo(1);
        assertThat(correlationIds(drain())).containsExactly(newest);
    }

    private String pending(String eventType) {
        String correlationId = UUID.randomUUID().toString();
        String payload = "INICIADA".equals(eventType)
                ? events.started(correlationId, Instant.now(), "GET", "/api/v1/users")
                : events.closed(correlationId, Instant.now(), null, null, AuditEvents.UNAUTHENTICATED, 401, 3);
        writer.insert(correlationId, eventType, payload);
        return correlationId;
    }

    private Map<String, Object> row(String correlationId, String eventType) {
        return jdbcTemplate.queryForMap("SELECT event_payload, centralized_at, last_attempt_at FROM audit_outbox "
                + "WHERE correlation_id = ? AND event_type = ?", correlationId, eventType);
    }

    /** Simula el paso del tiempo: el último intento ocurrió hace {@code ago}, según el reloj de la aplicación. */
    private void backdateAttempt(String correlationId, String eventType, Duration ago) {
        jdbcTemplate.update("UPDATE audit_outbox SET last_attempt_at = ? WHERE correlation_id = ? AND event_type = ?",
                Instant.now().minus(ago).atOffset(ZoneOffset.UTC), correlationId, eventType);
    }

    private void setCreatedAt(String correlationId, String eventType, Duration ago) {
        jdbcTemplate.update("UPDATE audit_outbox SET created_at = ? WHERE correlation_id = ? AND event_type = ?",
                Instant.now().minus(ago).atOffset(ZoneOffset.UTC), correlationId, eventType);
    }

    private void awaitCentralized(String correlationId, String eventType) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(row(correlationId, eventType).get("centralized_at")).isNotNull());
    }

    private void awaitAckQueueEmpty() {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(rabbitAdmin.getQueueInfo(ACK_QUEUE).getMessageCount()).isZero());
    }

    private String ack(String service, String correlationId, String eventType) throws Exception {
        return objectMapper.writeValueAsString(
                Map.of("service", service, "correlationId", correlationId, "eventType", eventType));
    }

    /** Simula el ACK de aplicación de Bitácora (4.3), enrutado a la cola de Identidad. */
    private void sendAck(String json) {
        rabbitTemplate.send(ACK_EXCHANGE, ACK_ROUTING_KEY, MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8))
                .setContentType("application/json").build());
    }

    private List<Message> drain() {
        List<Message> messages = new ArrayList<>();
        Message message;
        while ((message = rabbitTemplate.receive(EVENTS_QUEUE, 300)) != null) {
            messages.add(message);
        }
        return messages;
    }

    private List<String> correlationIds(List<Message> messages) throws Exception {
        List<String> ids = new ArrayList<>();
        for (Message message : messages) {
            ids.add(objectMapper.readTree(body(message)).get("correlationId").asText());
        }
        return ids;
    }

    private static String body(Message message) {
        return new String(message.getBody(), StandardCharsets.UTF_8);
    }
}
