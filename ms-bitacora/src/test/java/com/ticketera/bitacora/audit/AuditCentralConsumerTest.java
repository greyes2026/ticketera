package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.bitacora.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.ticketera.bitacora.audit.AuditTestTopology.ACK_EXCHANGE;
import static com.ticketera.bitacora.audit.AuditTestTopology.ACK_QUEUE;
import static com.ticketera.bitacora.audit.AuditTestTopology.ACK_ROUTING_KEY;
import static com.ticketera.bitacora.audit.AuditTestTopology.EVENTS_EXCHANGE;
import static com.ticketera.bitacora.audit.AuditTestTopology.EVENTS_QUEUE;
import static com.ticketera.bitacora.audit.AuditTestTopology.EVENTS_ROUTING_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tarea 4.3, parte A: consumidor central de {@code audit.events}. Persiste en {@code audit_logs} deduplicando por
 * {@code correlationId} y {@code eventType}, confirma el consumo y publica el ACK de aplicación al emisor.
 * <p>Los eventos de un emisor externo usan {@code service = identity}; la prueba declara
 * {@code identity.audit.ack} (con las propiedades del contrato) solo para observar sus ACK. El circuito completo
 * con outbox se prueba con Bitácora como emisor: su retransmisor se invoca directamente y el tiempo se simula
 * moviendo {@code last_attempt_at} hacia atrás, sin {@code sleep}.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "audit.consumer.enabled=true",
        "audit.ack.listener.enabled=true",
        "audit.consumer.retry.initial-interval=200ms",
        "audit.consumer.retry.max-interval=400ms",
        "audit.consumer.ack-confirm-timeout=2s",
        "audit.direct-publish.confirm-timeout=2s",
        "audit.relay.retry-after=60s"})
class AuditCentralConsumerTest extends AbstractIntegrationTest {

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    private static final String EMITTER = "identity";
    private static final String EMITTER_ACK_QUEUE = "identity.audit.ack";
    private static final String UNAVAILABLE_TABLE = "audit_logs_fuera_de_servicio";

    @MockitoSpyBean
    private AuditLogRepository repository;

    @MockitoSpyBean
    private AuditAckPublisher ackPublisher;

    @Autowired
    private AuditOutboxRelay relay;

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
        jdbcTemplate.update("DELETE FROM audit_logs");
        jdbcTemplate.update("DELETE FROM audit_outbox");
        rabbitAdmin.declareQueue(new Queue(EMITTER_ACK_QUEUE, true, false, false));
        rabbitAdmin.declareBinding(emitterAckBinding());
        rabbitAdmin.declareBinding(ownAckBinding());
        rabbitAdmin.purgeQueue(EMITTER_ACK_QUEUE, false);
    }

    @Test
    void laPrimeraEntregaSePersisteSeConfirmaYPublicaElAck() throws Exception {
        String correlationId = UUID.randomUUID().toString();

        send(started(correlationId));
        send(closed(correlationId));

        List<JsonNode> acks = receiveAcks(2);
        assertThat(acks).extracting(ack -> ack.get("eventType").asText())
                .containsExactlyInAnyOrder("INICIADA", "CIERRE");
        assertThat(acks).allSatisfy(ack -> {
            assertThat(ack.get("service").asText()).isEqualTo(EMITTER);
            assertThat(ack.get("correlationId").asText()).isEqualTo(correlationId);
            assertThat(ack.size()).as("solo service, correlationId y eventType").isEqualTo(3);
        });

        Map<String, Object> startedRow = row(correlationId, "INICIADA");
        assertThat(startedRow).containsEntry("service", EMITTER).containsEntry("method", "GET")
                .containsEntry("path", "/api/v1/users");
        assertThat(((Timestamp) startedRow.get("occurred_at")).toInstant())
                .isEqualTo(OffsetDateTime.parse("2026-12-15T18:00:00-03:00").toInstant());
        assertThat(startedRow.get("http_status")).isNull();
        assertThat(startedRow.get("authentication_result")).isNull();

        Map<String, Object> closedRow = row(correlationId, "CIERRE");
        assertThat(closedRow).containsEntry("service", EMITTER).containsEntry("user_id", "user-001")
                .containsEntry("roles", "[\"EVENT_OWNER\"]").containsEntry("authentication_result", "AUTHENTICATED")
                .containsEntry("http_status", 201).containsEntry("duration_ms", 1000L);
        assertThat(closedRow.get("parent_correlation_id")).isNull();
        assertThat(closedRow.get("method")).isNull();
        assertThat(closedRow.get("path")).isNull();

        InOrder order = inOrder(repository, ackPublisher);
        order.verify(repository).insertIfAbsent(any());
        order.verify(ackPublisher).publish(anyString(), anyString(), anyString());
        assertThat(totalMessages(EVENTS_QUEUE)).as("consumo confirmado").isZero();
    }

    @Test
    void unDuplicadoNoCreaOtraFilaPeroEmiteOtroAck() throws Exception {
        String correlationId = UUID.randomUUID().toString();

        send(started(correlationId));
        assertThat(receiveAcks(1)).hasSize(1);
        send(started(correlationId));

        List<JsonNode> acks = receiveAcks(1);
        assertThat(acks.get(0).get("correlationId").asText()).isEqualTo(correlationId);
        assertThat(acks.get(0).get("eventType").asText()).isEqualTo("INICIADA");
        assertThat(count(correlationId)).as("un único evento lógico").isEqualTo(1);
        verify(repository, times(2)).insertIfAbsent(any());
        verify(ackPublisher, times(2)).publish(EMITTER, correlationId, "INICIADA");
        assertThat(totalMessages(EVENTS_QUEUE)).isZero();
    }

    @Test
    void unCierreQueLlegaAntesQueSuInicioSeAceptaYSeAsociaPorCorrelationId() throws Exception {
        String correlationId = UUID.randomUUID().toString();

        send(closed(correlationId));
        assertThat(receiveAcks(1).get(0).get("eventType").asText()).isEqualTo("CIERRE");
        assertThat(count(correlationId)).isEqualTo(1);

        send(started(correlationId));
        assertThat(receiveAcks(1).get(0).get("eventType").asText()).isEqualTo("INICIADA");

        assertThat(jdbcTemplate.queryForList(
                "SELECT event_type FROM audit_logs WHERE correlation_id = ?", String.class, correlationId))
                .containsExactlyInAnyOrder("INICIADA", "CIERRE");
    }

    @Test
    void siFallaLaBaseNoConfirmaNiPublicaElAckYReintentaConEsperaHastaPersistir(CapturedOutput output)
            throws Exception {
        String correlationId = UUID.randomUUID().toString();
        List<Long> attempts = Collections.synchronizedList(new ArrayList<>());
        doAnswer(invocation -> {
            attempts.add(System.nanoTime());
            return invocation.callRealMethod();
        }).when(repository).insertIfAbsent(any());

        jdbcTemplate.execute("ALTER TABLE audit_logs RENAME TO " + UNAVAILABLE_TABLE);
        try {
            send(started(correlationId));

            await().atMost(Duration.ofSeconds(10)).until(() -> attempts.size() >= 3);
            verify(ackPublisher, never()).publish(anyString(), anyString(), anyString());
            assertThat(rabbitTemplate.receive(EMITTER_ACK_QUEUE)).as("sin ACK de aplicación").isNull();
            assertThat(totalMessages(EVENTS_QUEUE)).as("el mensaje no se pierde").isEqualTo(1);
            List<Long> snapshot = List.copyOf(attempts);
            for (int i = 1; i < snapshot.size(); i++) {
                assertThat(Duration.ofNanos(snapshot.get(i) - snapshot.get(i - 1)))
                        .as("espera antes de reintentar, sin bucle inmediato")
                        .isGreaterThanOrEqualTo(Duration.ofMillis(200));
            }
            assertThat(output.getAll()).contains("no se pudo persistir INICIADA (correlationId=" + correlationId);
        } finally {
            jdbcTemplate.execute("ALTER TABLE " + UNAVAILABLE_TABLE + " RENAME TO audit_logs");
        }

        List<JsonNode> acks = receiveAcks(1);
        assertThat(acks.get(0).get("correlationId").asText()).isEqualTo(correlationId);
        assertThat(count(correlationId)).isEqualTo(1);
        await().atMost(Duration.ofSeconds(5)).until(() -> totalMessages(EVENTS_QUEUE) == 0);
    }

    @Test
    void unMensajeMalFormadoSeRechazaSinReencolarYSinAck(CapturedOutput output) throws Exception {
        String correlationId = UUID.randomUUID().toString();
        Map<String, Object> withoutOccurredAt = started(correlationId);
        withoutOccurredAt.remove("occurredAt");
        Map<String, Object> unknownType = started(correlationId);
        unknownType.put("eventType", "OTRO");
        Map<String, Object> unknownService = started(correlationId);
        unknownService.put("service", "desconocido");
        Map<String, Object> closedWithoutStatus = closed(correlationId);
        closedWithoutStatus.remove("httpStatus");

        sendRaw("esto no es JSON".getBytes(StandardCharsets.UTF_8));
        send(withoutOccurredAt);
        send(unknownType);
        send(unknownService);
        send(closedWithoutStatus);
        String marker = UUID.randomUUID().toString();
        send(started(marker));

        // Un solo consumidor procesa en orden: cuando llega el ACK del marcador, los anteriores ya se procesaron.
        List<JsonNode> acks = receiveAcks(1);
        assertThat(acks.get(0).get("correlationId").asText()).isEqualTo(marker);
        assertThat(rabbitTemplate.receive(EMITTER_ACK_QUEUE)).as("ningún ACK para los mal formados").isNull();
        assertThat(count(correlationId)).isZero();
        verify(repository, times(1)).insertIfAbsent(any());
        assertThat(totalMessages(EVENTS_QUEUE)).as("rechazados sin reencolar").isZero();
        assertThat(output.getAll().split("se descarta un mensaje mal formado", -1)).hasSize(6);
    }

    @Test
    void camposNulosDeOtroTipoOEstadoFueraDeIntSeRechazanSinReencolarNiPersistirNiAck(CapturedOutput output)
            throws Exception {
        String correlationId = UUID.randomUUID().toString();
        Map<String, Object> serviceMissing = started(correlationId);
        serviceMissing.remove("service");
        Map<String, Object> serviceNull = started(correlationId);
        serviceNull.put("service", null);
        Map<String, Object> serviceNotText = started(correlationId);
        serviceNotText.put("service", 123);
        Map<String, Object> resultMissing = closed(correlationId);
        resultMissing.remove("authenticationResult");
        Map<String, Object> resultNull = closed(correlationId);
        resultNull.put("authenticationResult", null);
        Map<String, Object> resultNotText = closed(correlationId);
        resultNotText.put("authenticationResult", true);
        Map<String, Object> statusOutOfInt = closed(correlationId);
        statusOutOfInt.put("httpStatus", 4294967496L);

        for (Map<String, Object> event : List.of(serviceMissing, serviceNull, serviceNotText, resultMissing,
                resultNull, resultNotText, statusOutOfInt)) {
            send(event);
        }
        String marker = UUID.randomUUID().toString();
        send(started(marker));

        // Un solo consumidor procesa en orden: cuando llega el ACK del marcador, los anteriores ya se procesaron.
        List<JsonNode> acks = receiveAcks(1);
        assertThat(acks.get(0).get("correlationId").asText()).isEqualTo(marker);
        assertThat(rabbitTemplate.receive(EMITTER_ACK_QUEUE)).as("ningún ACK para los rechazados").isNull();
        assertThat(count(correlationId)).as("ninguno se persiste").isZero();
        assertThat(count(marker)).as("el mensaje válido posterior se procesa").isEqualTo(1);
        verify(repository, times(1)).insertIfAbsent(any());
        verify(ackPublisher, never()).publish(anyString(), eq(correlationId), anyString());
        assertThat(totalMessages(EVENTS_QUEUE)).as("rechazados sin reencolar").isZero();
        String logs = output.getAll();
        assertThat(occurrences(logs, "se descarta un mensaje mal formado")).isEqualTo(7);
        assertThat(occurrences(logs, "mal formado (service desconocido)")).isEqualTo(3);
        assertThat(occurrences(logs, "mal formado (CIERRE sin authenticationResult válido)")).isEqualTo(3);
        assertThat(occurrences(logs, "mal formado (CIERRE sin httpStatus válido)")).isEqualTo(1);
        assertThat(logs).as("el aviso no incluye el cuerpo del mensaje").doesNotContain(correlationId);
    }

    @Test
    void siFallaLaPublicacionDelAckRegistraUnAvisoYNoReencola(CapturedOutput output) throws Exception {
        String correlationId = UUID.randomUUID().toString();
        List<Boolean> results = Collections.synchronizedList(new ArrayList<>());
        doAnswer(invocation -> {
            Boolean result = (Boolean) invocation.callRealMethod();
            results.add(result);
            return result;
        }).when(ackPublisher).publish(anyString(), anyString(), anyString());
        rabbitAdmin.removeBinding(emitterAckBinding());

        send(started(correlationId));

        await().atMost(Duration.ofSeconds(10)).until(() -> results.size() == 1);
        assertThat(results).as("ACK devuelto por falta de ruta").containsExactly(false);
        assertThat(count(correlationId)).as("persistido antes del ACK").isEqualTo(1);
        // El publicador devuelve false antes de que el consumidor escriba el aviso: se espera a que aparezca.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(output.getAll())
                .contains("no se pudo publicar el ACK de INICIADA (correlationId=" + correlationId));
        assertThat(totalMessages(EVENTS_QUEUE)).as("consumo confirmado, no se reencola").isZero();
        verify(repository, times(1)).insertIfAbsent(any());
    }

    /**
     * Prueba clave: se pierde el primer ACK, el emisor reenvía al vencer el intervalo (simulado sin sleep), queda
     * una sola fila central por evento y el segundo ACK marca la outbox como centralizada.
     */
    @Test
    void siSePierdeElPrimerAckElReenvioNoDuplicaYElSegundoAckCentralizaLaOutbox() throws Exception {
        List<Boolean> results = Collections.synchronizedList(new ArrayList<>());
        doAnswer(invocation -> {
            Boolean result = (Boolean) invocation.callRealMethod();
            results.add(result);
            return result;
        }).when(ackPublisher).publish(anyString(), anyString(), anyString());

        mockMvc.perform(get("/api/v1/admin/audit-logs")).andExpect(status().isUnauthorized());
        String correlationId = jdbcTemplate.queryForObject(
                "SELECT DISTINCT correlation_id FROM audit_outbox", String.class);
        assertThat(pendingTypes(correlationId)).containsExactlyInAnyOrder("INICIADA", "CIERRE");

        // Primer envío: Bitácora persiste, pero el ACK se pierde (sin ruta hacia audit.audit.ack).
        rabbitAdmin.removeBinding(ownAckBinding());
        assertThat(relay.relayDue()).isEqualTo(2);
        await().atMost(Duration.ofSeconds(10)).until(() -> results.size() == 2);
        assertThat(results).containsExactly(false, false);
        assertThat(count(correlationId)).isEqualTo(2);
        assertThat(pendingTypes(correlationId)).as("sin ACK, la outbox sigue pendiente")
                .containsExactlyInAnyOrder("INICIADA", "CIERRE");

        // Reenvío: vence el intervalo de reintento y la ruta del ACK vuelve a estar disponible.
        rabbitAdmin.declareBinding(ownAckBinding());
        jdbcTemplate.update("UPDATE audit_outbox SET last_attempt_at = last_attempt_at - INTERVAL '5 minutes' "
                + "WHERE correlation_id = ?", correlationId);
        assertThat(relay.relayDue()).isEqualTo(2);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbcTemplate.queryForList(
                "SELECT event_type FROM audit_outbox WHERE correlation_id = ? AND centralized_at IS NOT NULL",
                String.class, correlationId)).containsExactlyInAnyOrder("INICIADA", "CIERRE"));
        assertThat(results).containsExactly(false, false, true, true);
        assertThat(jdbcTemplate.queryForList(
                "SELECT event_type FROM audit_logs WHERE correlation_id = ?", String.class, correlationId))
                .as("una sola fila central por evento").containsExactlyInAnyOrder("INICIADA", "CIERRE");
        verify(repository, times(4)).insertIfAbsent(any());
        assertThat(totalMessages(EVENTS_QUEUE)).isZero();
    }

    private static int occurrences(String text, String fragment) {
        return text.split(Pattern.quote(fragment), -1).length - 1;
    }

    private static Binding emitterAckBinding() {
        return new Binding(EMITTER_ACK_QUEUE, Binding.DestinationType.QUEUE, ACK_EXCHANGE, EMITTER, null);
    }

    private static Binding ownAckBinding() {
        return new Binding(ACK_QUEUE, Binding.DestinationType.QUEUE, ACK_EXCHANGE, ACK_ROUTING_KEY, null);
    }

    private static Map<String, Object> started(String correlationId) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("correlationId", correlationId);
        event.put("eventType", "INICIADA");
        event.put("service", EMITTER);
        event.put("occurredAt", "2026-12-15T18:00:00-03:00");
        event.put("method", "GET");
        event.put("path", "/api/v1/users");
        return event;
    }

    private static Map<String, Object> closed(String correlationId) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("correlationId", correlationId);
        event.put("parentCorrelationId", null);
        event.put("eventType", "CIERRE");
        event.put("service", EMITTER);
        event.put("occurredAt", "2026-12-15T18:00:01-03:00");
        event.put("userId", "user-001");
        event.put("roles", List.of("EVENT_OWNER"));
        event.put("authenticationResult", "AUTHENTICATED");
        event.put("httpStatus", 201);
        event.put("durationMs", 1000);
        return event;
    }

    private void send(Map<String, Object> event) throws Exception {
        sendRaw(objectMapper.writeValueAsBytes(event));
    }

    private void sendRaw(byte[] body) {
        rabbitTemplate.send(EVENTS_EXCHANGE, EVENTS_ROUTING_KEY, MessageBuilder.withBody(body)
                .setContentType("application/json")
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build());
    }

    private List<JsonNode> receiveAcks(int expected) throws IOException {
        List<JsonNode> acks = new ArrayList<>();
        for (int i = 0; i < expected; i++) {
            Message message = rabbitTemplate.receive(EMITTER_ACK_QUEUE, 10_000);
            assertThat(message).as("ACK %d de %d", i + 1, expected).isNotNull();
            acks.add(objectMapper.readTree(message.getBody()));
        }
        return acks;
    }

    private Map<String, Object> row(String correlationId, String eventType) {
        return jdbcTemplate.queryForMap("SELECT * FROM audit_logs WHERE correlation_id = ? AND event_type = ?",
                correlationId, eventType);
    }

    private int count(String correlationId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE correlation_id = ?", Integer.class, correlationId);
        return count == null ? 0 : count;
    }

    private List<String> pendingTypes(String correlationId) {
        return jdbcTemplate.queryForList(
                "SELECT event_type FROM audit_outbox WHERE correlation_id = ? AND centralized_at IS NULL",
                String.class, correlationId);
    }

    /** Mensajes de la cola listos y sin confirmar, según el broker. */
    private static int totalMessages(String queue) {
        String output = rabbitmqctl("list_queues", "name", "messages");
        return output.lines()
                .map(line -> line.split("\t"))
                .filter(columns -> columns.length == 2 && columns[0].equals(queue))
                .mapToInt(columns -> Integer.parseInt(columns[1].trim()))
                .findFirst()
                .orElseThrow();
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
