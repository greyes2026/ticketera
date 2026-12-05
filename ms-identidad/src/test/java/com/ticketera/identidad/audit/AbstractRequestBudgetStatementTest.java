package com.ticketera.identidad.audit;

import com.ticketera.identidad.audit.RequestBudgetSupport.LockHolder;
import com.ticketera.identidad.audit.RequestBudgetSupport.LockWatch;
import com.ticketera.identidad.audit.RequestBudgetSupport.SeenWait;
import com.ticketera.identidad.audit.RequestBudgetSupport.WaitObserver;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.RabbitMQContainer;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/**
 * B1, etapa 2c.1: sentencias de PostgreSQL que esperan un bloqueo tomado por la prueba desde una conexión propia,
 * fuera del pool. Dos bloqueos controlados: la misma clave única de la outbox insertada sin confirmar (espera el
 * {@code INSERT} de INICIADA) y un bloqueo exclusivo de la tabla que lee la operación. Un observador confirma en
 * {@code pg_stat_activity} que la sentencia medida espera un bloqueo cuyo titular es la conexión de la prueba.
 */
@DirtiesContext
abstract class AbstractRequestBudgetStatementTest extends AbstractIntegrationTest {

    static final String OUTBOX_INSERT = "INSERT INTO audit_outbox";

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    AuditOutboxWriter outboxWriter;

    final ExecutorService executor = Executors.newSingleThreadExecutor();
    final AtomicReference<LockHolder> outboxHolder = new AtomicReference<>();
    final AtomicReference<Long> outboxInsertStart = new AtomicReference<>();
    LockWatch watch;
    int referenceStatus;

    @BeforeEach
    void setUpStatement() throws Exception {
        watch = new LockWatch(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        referenceStatus = mockMvc.perform(RequestBudgetSupport.measuredRequest()).andReturn().getResponse()
                .getStatus();
        jdbcTemplate.update("DELETE FROM audit_outbox");
    }

    @AfterEach
    void tearDownStatement() throws Exception {
        LockHolder holder = outboxHolder.getAndSet(null);
        if (holder != null) {
            holder.close();
        }
        executor.shutdownNow();
        reset(outboxWriter);
        watch.close();
        jdbcTemplate.update("DELETE FROM audit_outbox");
    }

    LockHolder newHolder() throws SQLException {
        return new LockHolder(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    /** Antes del INSERT real de INICIADA, la prueba inserta sin confirmar la misma clave desde su conexión. */
    void lockOutboxKeyOfStarted() {
        doAnswer(invocation -> {
            LockHolder holder = newHolder();
            holder.insertOutboxKey(invocation.getArgument(0), AuditEvents.STARTED);
            outboxHolder.set(holder);
            outboxInsertStart.set(System.nanoTime());
            return invocation.callRealMethod();
        }).when(outboxWriter).insert(anyString(), eq(AuditEvents.STARTED), anyString());
    }

    Future<String> submitRequest() {
        return executor.submit(() -> {
            try {
                return "HTTP " + mockMvc.perform(RequestBudgetSupport.measuredRequest()).andReturn().getResponse()
                        .getStatus();
            } catch (Exception exception) {
                return "excepción sin manejar (" + sqlState(exception) + ")";
            }
        });
    }

    static List<SeenWait> matching(WaitObserver observer, boolean outbox) {
        return observer.seen().stream().filter(wait -> wait.query().startsWith(OUTBOX_INSERT) == outbox).toList();
    }

    static String sqlState(Throwable throwable) {
        for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return "SQLState " + sql.getSQLState();
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return throwable.getClass().getSimpleName();
    }
}
