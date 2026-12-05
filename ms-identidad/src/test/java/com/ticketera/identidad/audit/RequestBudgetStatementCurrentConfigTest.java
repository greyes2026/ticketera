package com.ticketera.identidad.audit;

import com.ticketera.identidad.audit.RequestBudgetSupport.LockHolder;
import com.ticketera.identidad.audit.RequestBudgetSupport.SeenWait;
import com.ticketera.identidad.audit.RequestBudgetSupport.WaitObserver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * B1, etapa 2c.1, configuración vigente: sin {@code audit.outbox.statement-timeout} ni {@code statement_timeout} de
 * sesión, una sentencia bloqueada espera mientras dure el bloqueo. La prueba confirma la espera, la observa durante
 * {@link #OBSERVATION} y la corta soltando el bloqueo; ese lapso es de la prueba, no un límite del servicio.
 */
class RequestBudgetStatementCurrentConfigTest extends AbstractRequestBudgetStatementTest {

    private static final Duration OBSERVATION = Duration.ofSeconds(5);
    private static final String EFFECTIVE = "sin statement_timeout (ni de outbox ni de sesión)";

    @Test
    @Timeout(60)
    void elInsertDeIniciadaEsperaMientrasDureElBloqueo() throws Exception {
        lockOutboxKeyOfStarted();
        Future<String> outcome = submitRequest();
        await().atMost(Duration.ofSeconds(10)).until(() -> outboxHolder.get() != null);
        int holderPid = outboxHolder.get().pid();
        try (WaitObserver observer = new WaitObserver(watch, holderPid)) {
            await().atMost(Duration.ofSeconds(10)).until(() -> !matching(observer, true).isEmpty());
            await().during(OBSERVATION).atMost(OBSERVATION.plusSeconds(2))
                    .until(() -> !outcome.isDone() && !watch.blockedBy(holderPid).isEmpty());
            long waited = RequestBudgetSupport.elapsedMillis(outboxInsertStart.get());
            RequestBudgetSupport.report("INSERT de INICIADA en la outbox bajo bloqueo de clave, configuración vigente",
                    EFFECTIVE, "seguía esperando al cortar a los " + waited + " ms", "sin cota demostrada");
        }
        outboxHolder.getAndSet(null).close();
        String result = outcome.get(10, TimeUnit.SECONDS);
        assertThat(result).as("al soltar el bloqueo la solicitud sigue normalmente")
                .isEqualTo("HTTP " + referenceStatus);
    }

    @Test
    @Timeout(60)
    void laSentenciaDeLaOperacionEsperaMientrasDureElBloqueo() throws Exception {
        LockHolder holder = newHolder();
        boolean released = false;
        try {
            holder.lockTable(RequestBudgetSupport.OPERATION_TABLE);
            Future<String> outcome;
            List<SeenWait> waits;
            try (WaitObserver observer = new WaitObserver(watch, holder.pid())) {
                long start = System.nanoTime();
                outcome = submitRequest();
                await().atMost(Duration.ofSeconds(10)).until(() -> !matching(observer, false).isEmpty());
                await().during(OBSERVATION).atMost(OBSERVATION.plusSeconds(2))
                        .until(() -> !outcome.isDone() && !watch.blockedBy(holder.pid()).isEmpty());
                waits = matching(observer, false);
                RequestBudgetSupport.report("sentencia de la operación bajo bloqueo de "
                        + RequestBudgetSupport.OPERATION_TABLE + ", configuración vigente (" + waits.get(0).query()
                        + ")", EFFECTIVE, "seguía esperando al cortar; solicitud en curso hace "
                        + RequestBudgetSupport.elapsedMillis(start) + " ms", "sin cota demostrada");
            }
            holder.close();
            released = true;
            assertThat(waits).as("la sentencia bloqueada no es el INSERT de la outbox").isNotEmpty();
            assertThat(outcome.get(10, TimeUnit.SECONDS)).isEqualTo("HTTP " + referenceStatus);
        } finally {
            if (!released) {
                holder.close();
            }
        }
    }
}
