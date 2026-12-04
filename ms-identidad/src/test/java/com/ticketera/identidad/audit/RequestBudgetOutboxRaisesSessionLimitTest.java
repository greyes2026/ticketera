package com.ticketera.identidad.audit;

import com.ticketera.identidad.audit.RequestBudgetSupport.LockHolder;
import com.ticketera.identidad.audit.RequestBudgetSupport.LockWait;
import com.ticketera.identidad.audit.RequestBudgetSupport.LockWatch;
import com.ticketera.identidad.audit.RequestBudgetSupport.SeenWait;
import com.ticketera.identidad.audit.RequestBudgetSupport.WaitObserver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

/**
 * B1, etapa 2c.2b, límites activados solo en esta prueba: {@code statement_timeout} de sesión de 1 s en cada
 * conexión del pool y {@code audit.outbox.statement-timeout=3s}. El {@code SET LOCAL} de la outbox eleva el límite
 * dentro de su transacción: el {@code INSERT} de INICIADA, bloqueado por la misma clave insertada sin confirmar desde
 * la conexión de la prueba, supera 1 s y se cancela cerca de los 3 s con SQLState 57014.
 */
@TestPropertySource(properties = {"audit.outbox.statement-timeout=3s",
        "spring.datasource.hikari.connection-init-sql=SET statement_timeout = 1000"})
class RequestBudgetOutboxRaisesSessionLimitTest extends AbstractRequestBudgetStatementTest {

    private static final long SESSION_LIMIT_MILLIS = 1_000;
    private static final long OUTBOX_LIMIT_MILLIS = 3_000;
    private static final long SLACK_MILLIS = 2_000;

    @Test
    @Timeout(60)
    void laOutboxElevaElLimiteDeSesionDentroDeSuTransaccion() throws Exception {
        AtomicReference<Long> insertMillis = new AtomicReference<>();
        AtomicReference<String> insertFailure = new AtomicReference<>();
        doAnswer(invocation -> {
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

        Future<String> outcome = submitRequest();
        await().atMost(Duration.ofSeconds(10)).until(() -> outboxHolder.get() != null);
        int holderPid = outboxHolder.get().pid();
        List<SeenWait> waits;
        LockWait blocked;
        try (WaitObserver observer = new WaitObserver(watch, holderPid);
             LockWatch probe = new LockWatch(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            blocked = await().atMost(Duration.ofSeconds(5)).until(() -> probe.blockedBy(holderPid),
                    found -> !found.isEmpty()).get(0);
            await().atMost(Duration.ofSeconds(15)).until(() -> insertMillis.get() != null);
            waits = matching(observer, true);
        }
        String result = outcome.get(20, TimeUnit.SECONDS);

        assertThat(blocked.query()).as("la sentencia bloqueada es el INSERT de la outbox").startsWith(OUTBOX_INSERT);
        assertThat(blocked.blockers()).as("la bloquea la sesión de la prueba").contains(holderPid);
        assertThat(waits).as("el observador vio la espera").isNotEmpty();
        assertThat(waits.get(0).seenMillis()).as("la espera superó el límite de sesión")
                .isGreaterThan(SESSION_LIMIT_MILLIS);
        assertThat(insertFailure.get()).isEqualTo("QueryTimeoutException, SQLState 57014");
        assertThat(insertMillis.get()).isBetween(OUTBOX_LIMIT_MILLIS, OUTBOX_LIMIT_MILLIS + SLACK_MILLIS);
        assertThat(result).as("el respaldo publicó INICIADA y la solicitud siguió")
                .isEqualTo("HTTP " + referenceStatus);
        RequestBudgetSupport.report("INSERT de INICIADA bajo bloqueo de clave, outbox mayor que la sesión",
                "statement_timeout de sesión 1 s y audit.outbox.statement-timeout 3 s (solo en la prueba)",
                "pid " + blocked.pid() + " bloqueado por la sesión de la prueba (pid " + holderPid
                        + "); espera observada " + waits.get(0).seenMillis() + " ms; INSERT " + insertMillis.get()
                        + " ms, " + insertFailure.get() + "; solicitud: " + result,
                "SET LOCAL eleva el límite de sesión: verificado");
    }
}
