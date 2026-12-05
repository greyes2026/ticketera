package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.audit.RequestBudgetSupport.LockHolder;
import com.ticketera.identidad.audit.RequestBudgetSupport.LockWait;
import com.ticketera.identidad.audit.RequestBudgetSupport.LockWatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/**
 * B1, etapa 2c.2b: sin {@code audit.outbox.statement-timeout}, la outbox hereda el {@code statement_timeout} de
 * sesión de 1 s, activado solo en esta prueba. El {@code INSERT} de INICIADA, bloqueado por la misma clave insertada
 * sin confirmar desde la conexión de la prueba, se cancela cerca de 1 s con SQLState 57014, e INICIADA sigue por el
 * respaldo con RabbitMQ sano: se verifica el resultado del publicador y el mensaje en {@code audit.events}.
 */
@TestPropertySource(properties = "spring.datasource.hikari.connection-init-sql=SET statement_timeout = 1000")
class RequestBudgetOutboxInheritsSessionLimitTest extends AbstractRequestBudgetStatementTest {

    private static final long SESSION_LIMIT_MILLIS = 1_000;
    private static final long SLACK_MILLIS = 2_000;
    private static final String QUEUE = AuditTestTopology.EVENTS_QUEUE;

    @MockitoSpyBean
    private AuditDirectPublisher directPublisher;

    @Autowired
    private AuditFallbackPublisher fallbackPublisher;

    @Autowired
    private Environment environment;

    @Autowired
    private RabbitAdmin rabbitAdmin;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private final Map<String, Boolean> published = new ConcurrentHashMap<>();

    @BeforeEach
    void setUpQueue() {
        rabbitAdmin.initialize();
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        rabbitAdmin.purgeQueue(QUEUE, false);
    }

    @AfterEach
    void tearDownQueue() {
        reset(directPublisher);
        rabbitAdmin.purgeQueue(QUEUE, false);
    }

    @Test
    @Timeout(60)
    void sinPropiedadPropiaLaOutboxHeredaElLimiteDeSesionYSigueElRespaldo() throws Exception {
        assertThat(environment.containsProperty("audit.outbox.statement-timeout")).as("sin límite propio").isFalse();
        assertThat(fallbackPublisher.isEnabled()).as("respaldo vigente: publicación directa").isFalse();
        AtomicReference<String> correlationId = new AtomicReference<>();
        AtomicReference<Long> insertMillis = new AtomicReference<>();
        AtomicReference<String> insertFailure = new AtomicReference<>();
        doAnswer(invocation -> {
            correlationId.set(invocation.getArgument(0));
            LockHolder holder = newHolder();
            holder.insertOutboxKey(invocation.getArgument(0), AuditEvents.STARTED);
            outboxHolder.set(holder);
            long start = System.nanoTime();
            try {
                return invocation.callRealMethod();
            } catch (RuntimeException exception) {
                insertMillis.set(RequestBudgetSupport.elapsedMillis(start));
                insertFailure.set(exception.getClass().getSimpleName() + ", " + sqlState(exception));
                throw exception;
            }
        }).when(outboxWriter).insert(anyString(), eq(AuditEvents.STARTED), anyString());
        doAnswer(invocation -> {
            Boolean result = (Boolean) invocation.callRealMethod();
            published.put(invocation.getArgument(1), result);
            return result;
        }).when(directPublisher).publish(anyString(), anyString(), anyString());

        Future<String> outcome = submitRequest();
        await().atMost(Duration.ofSeconds(10)).until(() -> outboxHolder.get() != null);
        int holderPid = outboxHolder.get().pid();
        LockWait blocked;
        try (LockWatch probe = new LockWatch(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            blocked = await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(20))
                    .until(() -> probe.blockedBy(holderPid), found -> !found.isEmpty()).get(0);
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> insertMillis.get() != null);
        String result = outcome.get(20, TimeUnit.SECONDS);
        outboxHolder.getAndSet(null).close();

        assertThat(blocked.query()).as("la sentencia bloqueada es el INSERT de la outbox").startsWith(OUTBOX_INSERT);
        assertThat(blocked.blockers()).as("la bloquea la sesión de la prueba").contains(holderPid);
        assertThat(insertFailure.get()).isEqualTo("QueryTimeoutException, SQLState 57014");
        assertThat(insertMillis.get()).isBetween(SESSION_LIMIT_MILLIS, SESSION_LIMIT_MILLIS + SLACK_MILLIS);

        assertThat(published).as("solo INICIADA fue por el respaldo, y el broker la confirmó")
                .containsExactly(Map.entry(AuditEvents.STARTED, true));
        Message message = rabbitTemplate.receive(QUEUE, 5_000);
        assertThat(message).as("INICIADA publicada por el respaldo").isNotNull();
        JsonNode event = objectMapper.readTree(message.getBody());
        assertThat(event.get("correlationId").asText()).isEqualTo(correlationId.get());
        assertThat(event.get("eventType").asText()).isEqualTo(AuditEvents.STARTED);
        assertThat(rabbitTemplate.receive(QUEUE, 1_000)).as("una sola copia, sin CIERRE").isNull();
        assertThat(jdbcTemplate.queryForList("SELECT event_type FROM audit_outbox WHERE correlation_id = ?",
                String.class, correlationId.get())).as("INICIADA no quedó en la outbox; CIERRE sí")
                .isEqualTo(List.of(AuditEvents.CLOSED));
        assertThat(result).as("la solicitud siguió").isEqualTo("HTTP " + referenceStatus);

        RequestBudgetSupport.report("INSERT de INICIADA bajo bloqueo de clave, outbox sin propiedad propia",
                "statement_timeout de sesión 1 s (solo en la prueba); audit.outbox.statement-timeout ausente",
                "pid " + blocked.pid() + " bloqueado por la sesión de la prueba (pid " + holderPid + "); INSERT "
                        + insertMillis.get() + " ms, " + insertFailure.get() + "; respaldo: publicación directa "
                        + "confirmada y mensaje INICIADA en " + QUEUE + "; solicitud: " + result,
                "la outbox hereda el límite de sesión: verificado");
    }
}
