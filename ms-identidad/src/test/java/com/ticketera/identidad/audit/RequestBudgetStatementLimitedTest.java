package com.ticketera.identidad.audit;

import com.ticketera.identidad.audit.RequestBudgetSupport.LockHolder;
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
 * B1, etapa 2c.1, límites activados solo en esta prueba: {@code audit.outbox.statement-timeout=1s} para el
 * {@code INSERT} de la outbox y {@code statement_timeout} de sesión de 2 s en cada conexión del pool
 * ({@code spring.datasource.hikari.connection-init-sql}) para las sentencias de la operación. No cambia la
 * configuración de producción. Con el bloqueo tomado por la prueba, cada sentencia se cancela con SQLState 57014
 * cerca de su límite; el observador confirma que esperaba el bloqueo de la prueba.
 */
@TestPropertySource(properties = {"audit.outbox.statement-timeout=1s",
        "spring.datasource.hikari.connection-init-sql=SET statement_timeout = 2000"})
class RequestBudgetStatementLimitedTest extends AbstractRequestBudgetStatementTest {

    private static final long OUTBOX_LIMIT_MILLIS = 1_000;
    private static final long SESSION_LIMIT_MILLIS = 2_000;
    private static final long SLACK_MILLIS = 2_000;

    @Test
    @Timeout(60)
    void elInsertDeIniciadaSeCancelaAlVencerElLimiteDeLaOutbox() throws Exception {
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
        List<SeenWait> waits;
        try (WaitObserver observer = new WaitObserver(watch, outboxHolder.get().pid())) {
            await().atMost(Duration.ofSeconds(10)).until(() -> insertMillis.get() != null);
            waits = matching(observer, true);
        }
        String result = outcome.get(20, TimeUnit.SECONDS);

        assertThat(waits).as("el INSERT esperaba el bloqueo de la prueba").isNotEmpty();
        assertThat(insertFailure.get()).isEqualTo("QueryTimeoutException, SQLState 57014");
        assertThat(insertMillis.get()).isBetween(OUTBOX_LIMIT_MILLIS, OUTBOX_LIMIT_MILLIS + SLACK_MILLIS);
        assertThat(result).as("el respaldo publicó INICIADA y la solicitud siguió")
                .isEqualTo("HTTP " + referenceStatus);
        RequestBudgetSupport.report("INSERT de INICIADA en la outbox bajo bloqueo de clave, límite de prueba",
                "audit.outbox.statement-timeout 1 s (solo en la prueba)", insertMillis.get() + " ms, "
                        + insertFailure.get() + "; solicitud: " + result,
                "límite configurado solo en prueba y verificado");
    }

    @Test
    @Timeout(60)
    void laSentenciaDeLaOperacionSeCancelaAlVencerElLimiteDeSesion() throws Exception {
        LockHolder holder = newHolder();
        try {
            holder.lockTable(RequestBudgetSupport.OPERATION_TABLE);
            List<SeenWait> waits;
            String result;
            long total;
            try (WaitObserver observer = new WaitObserver(watch, holder.pid())) {
                long start = System.nanoTime();
                Future<String> outcome = submitRequest();
                result = outcome.get(20, TimeUnit.SECONDS);
                total = RequestBudgetSupport.elapsedMillis(start);
                waits = matching(observer, false);
            }

            assertThat(waits).as("la sentencia de la operación esperaba el bloqueo de la prueba").isNotEmpty();
            assertThat(result).isEqualTo("excepción sin manejar (SQLState 57014)");
            long seen = waits.get(0).seenMillis();
            assertThat(seen).as("espera observada hasta la cancelación")
                    .isBetween(SESSION_LIMIT_MILLIS - 200, SESSION_LIMIT_MILLIS + SLACK_MILLIS);
            assertThat(total).isLessThan(SESSION_LIMIT_MILLIS + SLACK_MILLIS + 1_000);
            RequestBudgetSupport.report("sentencia de la operación bajo bloqueo de "
                    + RequestBudgetSupport.OPERATION_TABLE + ", límite de prueba (" + waits.get(0).query() + ")",
                    "statement_timeout de sesión 2 s (solo en la prueba)", "espera observada " + seen
                            + " ms; solicitud " + total + " ms, " + result,
                    "límite configurado solo en prueba y verificado");
        } finally {
            holder.close();
        }
    }
}
