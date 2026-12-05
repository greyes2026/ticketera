package com.ticketera.identidad.audit;

import com.ticketera.identidad.audit.RequestBudgetSupport.Acquisition;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.RabbitMQContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1, etapa 2c.1: adquisición de conexiones con el pool de Hikari agotado por la prueba. Cada subclase tiene su propio
 * contexto y pool; la prueba toma todas las conexiones de ese pool antes de la solicitud. Se registran las
 * adquisiciones que hace el hilo de la solicitud, con su tramo, duración y resultado, sin suponer cuántas son. Un
 * observador confirma con el MXBean del pool que la solicitud espera una conexión. El RabbitMQ propio está sano: el
 * respaldo de la outbox funciona y no es parte de lo medido.
 */
@Import(RequestBudgetSupport.Recording.class)
@DirtiesContext
abstract class AbstractRequestBudgetHikariTest extends AbstractIntegrationTest {

    /** Plazo de seguridad de la prueba; no es un límite del servicio. */
    private static final long SAFETY_SECONDS = 200;

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DataSource dataSource;

    /** Duración esperada de cada adquisición fallida: el {@code connectionTimeout} efectivo. */
    abstract long expectedAcquisitionMillis();

    abstract String scenario();

    abstract String effectiveValue();

    abstract String classification();

    @BeforeEach
    void setUp() {
        RequestBudgetSupport.reset();
    }

    @Test
    @Timeout(SAFETY_SECONDS + 30)
    void solicitudConElPoolAgotado() throws Exception {
        List<Connection> held = RequestBudgetSupport.exhaust(dataSource);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AtomicInteger maxAwaiting = new AtomicInteger();
        Thread poolWatch = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    maxAwaiting.accumulateAndGet(RequestBudgetSupport.threadsAwaitingConnection(dataSource), Math::max);
                    Thread.sleep(20);
                } catch (Exception exception) {
                    return;
                }
            }
        }, "observador-del-pool");
        try {
            poolWatch.start();
            long start = System.nanoTime();
            Future<String> outcome = executor.submit(() -> {
                RequestBudgetSupport.trackCurrentThread();
                try {
                    return "HTTP " + mockMvc.perform(RequestBudgetSupport.measuredRequest()).andReturn()
                            .getResponse().getStatus();
                } catch (Exception exception) {
                    return "excepción sin manejar: " + rootCause(exception).getClass().getSimpleName();
                }
            });
            String result;
            try {
                result = outcome.get(SAFETY_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException exception) {
                RequestBudgetSupport.report(scenario() + ": solicitud completa", effectiveValue(),
                        "seguía esperando al cortar a los " + SAFETY_SECONDS + " s", "sin cota demostrada");
                throw exception;
            }
            long total = RequestBudgetSupport.elapsedMillis(start);
            List<Acquisition> acquisitions = RequestBudgetSupport.acquisitions();

            assertThat(maxAwaiting.get()).as("la solicitud esperó una conexión del pool agotado").isPositive();
            assertThat(acquisitions).as("adquisiciones observadas en el hilo de la solicitud").isNotEmpty();
            for (Acquisition acquisition : acquisitions) {
                RequestBudgetSupport.report(scenario() + ": adquisición en " + acquisition.segment(),
                        effectiveValue(), acquisition.elapsedMillis() + " ms, " + acquisition.outcome(),
                        classification());
                assertThat(acquisition.outcome()).isEqualTo("falló: SQLTransientConnectionException");
                assertThat(acquisition.elapsedMillis()).isBetween(expectedAcquisitionMillis() - 50,
                        expectedAcquisitionMillis() + 3_000);
            }
            RequestBudgetSupport.report(scenario() + ": solicitud completa (" + acquisitions.size()
                    + " adquisiciones observadas)", effectiveValue(), total + " ms, " + result, "solo observación");
        } finally {
            poolWatch.interrupt();
            RequestBudgetSupport.closeAll(held);
            executor.shutdownNow();
        }
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable cause = throwable;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause;
    }
}
