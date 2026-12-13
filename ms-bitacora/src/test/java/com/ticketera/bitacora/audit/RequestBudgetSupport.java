package com.ticketera.bitacora.audit;

import com.ticketera.bitacora.support.TestJwt;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;
import java.io.Closeable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * B1, etapa 2c.1: apoyo de las pruebas de medición del presupuesto HTTP. Solo para pruebas; no cambia la
 * configuración ni el código de producción.
 *
 * <ul>
 *   <li>{@link Recording} envuelve el {@link DataSource} del contexto para registrar cada adquisición de conexión del
 *       hilo de la solicitud medida: duración con {@link System#nanoTime()}, resultado y tramo (deducido de la pila de
 *       llamadas). No supone cuántas adquisiciones hace una solicitud: registra las que ocurren.</li>
 *   <li>{@link LockWatch} consulta {@code pg_stat_activity} desde una conexión propia, fuera del pool, para confirmar
 *       que la sentencia medida espera un bloqueo cuyo titular es la conexión de la prueba.</li>
 * </ul>
 */
final class RequestBudgetSupport {

    /** Adquisición de conexión observada en el hilo medido. */
    record Acquisition(String segment, long elapsedMillis, String outcome) {
    }

    /** Sentencia en espera de un bloqueo, vista en {@code pg_stat_activity}. */
    record LockWait(int pid, String query, List<Integer> blockers) {
    }

    /** Tabla que lee la operación medida; la prueba la bloquea para hacer esperar su sentencia. */
    static final String OPERATION_TABLE = "audit_logs";

    private static final List<Acquisition> ACQUISITIONS = new CopyOnWriteArrayList<>();
    private static volatile Thread tracked;

    private RequestBudgetSupport() {
    }

    /** Solicitud medida: búsqueda administrativa, auditada y con acceso a la base. */
    static MockHttpServletRequestBuilder measuredRequest() {
        return get("/api/v1/admin/audit-logs").param("page", "1").param("size", "20").param("service", "sales")
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.valid("admin-001", "ADMINISTRADOR")));
    }

    static void reset() {
        ACQUISITIONS.clear();
        tracked = null;
    }

    /** Desde ahora se registran las adquisiciones del hilo actual (el de la solicitud medida). */
    static void trackCurrentThread() {
        tracked = Thread.currentThread();
    }

    static List<Acquisition> acquisitions() {
        return List.copyOf(ACQUISITIONS);
    }

    static long elapsedMillis(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    /** Línea de medición para el informe: escenario, valor efectivo, observado y resultado. */
    static void report(String scenario, String effective, String observed, String result) {
        System.out.println("MEDICION | " + scenario + " | valor efectivo: " + effective + " | observado: " + observed
                + " | resultado: " + result);
    }

    /** Toma todas las conexiones del pool del contexto, para agotarlo. */
    static List<Connection> exhaust(DataSource dataSource) throws SQLException {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        List<Connection> held = new ArrayList<>();
        for (int i = 0; i < hikari.getMaximumPoolSize(); i++) {
            held.add(dataSource.getConnection());
        }
        return held;
    }

    static int threadsAwaitingConnection(DataSource dataSource) throws SQLException {
        return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getThreadsAwaitingConnection();
    }

    static void closeAll(List<Connection> connections) {
        for (Connection connection : connections) {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // Se cierra lo que se pueda; la prueba ya terminó de medir.
            }
        }
    }

    /** Tramo de la solicitud según la pila de llamadas del hilo que pide la conexión. */
    static String segment(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            if (frame.getClassName().endsWith(".HttpAuditFilter")) {
                if (frame.getMethodName().equals("recordStarted")) {
                    return "INICIADA (outbox)";
                }
                if (frame.getMethodName().equals("recordClosed")) {
                    return "CIERRE (outbox)";
                }
            }
        }
        for (StackTraceElement frame : stack) {
            String name = frame.getClassName();
            // Fuera de INICIADA y CIERRE, la primera clase propia de la pila es la de la operación.
            if (name.startsWith("com.ticketera.") && !name.contains("RequestBudgetSupport") && !name.contains("$$")) {
                return "operación (" + name.substring(name.lastIndexOf('.') + 1) + "." + frame.getMethodName() + ")";
            }
        }
        return "otro";
    }

    /** Registra en el contexto de prueba el {@link DataSource} con registro de adquisiciones. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Recording {

        @Bean
        static BeanPostProcessor acquisitionRecordingPostProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    return bean instanceof HikariDataSource hikari ? new RecordingDataSource(hikari) : bean;
                }
            };
        }
    }

    /** Delega en el pool real y registra las adquisiciones del hilo medido. */
    static final class RecordingDataSource extends DelegatingDataSource implements Closeable {

        RecordingDataSource(HikariDataSource target) {
            super(target);
        }

        @Override
        public Connection getConnection() throws SQLException {
            if (Thread.currentThread() != tracked) {
                return super.getConnection();
            }
            String segment = segment(Thread.currentThread().getStackTrace());
            long start = System.nanoTime();
            try {
                Connection connection = super.getConnection();
                ACQUISITIONS.add(new Acquisition(segment, elapsedMillis(start), "obtenida"));
                return connection;
            } catch (SQLException | RuntimeException exception) {
                ACQUISITIONS.add(new Acquisition(segment, elapsedMillis(start),
                        "falló: " + exception.getClass().getSimpleName()));
                throw exception;
            }
        }

        @Override
        public void close() {
            ((HikariDataSource) obtainTargetDataSource()).close();
        }
    }

    /** Conexión propia, fuera del pool, para tomar bloqueos y observar {@code pg_stat_activity}. */
    static final class LockWatch implements AutoCloseable {

        private final Connection connection;

        LockWatch(String url, String user, String password) throws SQLException {
            this.connection = DriverManager.getConnection(url, user, password);
        }

        /** Sentencias activas de la base que esperan un bloqueo. */
        List<LockWait> lockWaits() throws SQLException {
            List<LockWait> waits = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement("SELECT pid, left(query, 120), "
                    + "pg_blocking_pids(pid) FROM pg_stat_activity WHERE datname = current_database() "
                    + "AND state = 'active' AND wait_event_type = 'Lock' AND pid <> pg_backend_pid()");
                 ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    List<Integer> blockers = new ArrayList<>();
                    for (Integer blocker : (Integer[]) rows.getArray(3).getArray()) {
                        blockers.add(blocker);
                    }
                    waits.add(new LockWait(rows.getInt(1), rows.getString(2), blockers));
                }
            }
            return waits;
        }

        /** Esperas de bloqueo cuyo titular es la conexión con ese {@code pid}. */
        List<LockWait> blockedBy(int holderPid) throws SQLException {
            return lockWaits().stream().filter(wait -> wait.blockers().contains(holderPid)).toList();
        }

        @Override
        public void close() throws SQLException {
            connection.close();
        }
    }

    /** Primera y última vez que se vio una sentencia esperando un bloqueo, con reloj monotónico. */
    record SeenWait(String query, long firstNanos, long lastNanos) {
        long seenMillis() {
            return TimeUnit.NANOSECONDS.toMillis(lastNanos - firstNanos);
        }
    }

    /** Observa en segundo plano, cada 20 ms, las sentencias bloqueadas por un titular dado. */
    static final class WaitObserver implements AutoCloseable {

        private final Map<String, SeenWait> seen = new ConcurrentHashMap<>();
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final Thread thread;

        WaitObserver(LockWatch watch, int holderPid) {
            thread = new Thread(() -> {
                while (running.get()) {
                    try {
                        long now = System.nanoTime();
                        for (LockWait wait : watch.blockedBy(holderPid)) {
                            seen.merge(wait.query(), new SeenWait(wait.query(), now, now),
                                    (old, current) -> new SeenWait(old.query(), old.firstNanos(), now));
                        }
                        Thread.sleep(20);
                    } catch (InterruptedException exception) {
                        return;
                    } catch (SQLException exception) {
                        throw new IllegalStateException(exception);
                    }
                }
            }, "observador-de-bloqueos");
            thread.setDaemon(true);
            thread.start();
        }

        List<SeenWait> seen() {
            return List.copyOf(seen.values());
        }

        @Override
        public void close() throws InterruptedException {
            running.set(false);
            thread.join(2_000);
        }
    }

    /** Conexión de la prueba, fuera del pool, que toma y suelta un bloqueo. */
    static final class LockHolder implements AutoCloseable {

        private final Connection connection;
        private final int pid;

        LockHolder(String url, String user, String password) throws SQLException {
            this.connection = DriverManager.getConnection(url, user, password);
            this.connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement("SELECT pg_backend_pid()");
                 ResultSet rows = statement.executeQuery()) {
                rows.next();
                this.pid = rows.getInt(1);
            }
        }

        int pid() {
            return pid;
        }

        /** Bloqueo exclusivo de una tabla: cualquier lectura o escritura sobre ella espera. */
        void lockTable(String table) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(
                    "LOCK TABLE " + table + " IN ACCESS EXCLUSIVE MODE")) {
                statement.execute();
            }
        }

        /** Inserta sin confirmar la misma clave única: otro INSERT con esa clave espera la resolución. */
        void insertOutboxKey(String correlationId, String eventType) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO audit_outbox (correlation_id, event_type, event_payload) VALUES (?, ?, '{}')")) {
                statement.setString(1, correlationId);
                statement.setString(2, eventType);
                statement.executeUpdate();
            }
        }

        /** Suelta el bloqueo sin dejar datos. */
        @Override
        public void close() throws SQLException {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }
}
