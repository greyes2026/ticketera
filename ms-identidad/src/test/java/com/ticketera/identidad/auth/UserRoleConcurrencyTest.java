package com.ticketera.identidad.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import com.ticketera.identidad.support.TestJwt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Idempotencia de PUT y DELETE de EVENT_OWNER bajo concurrencia (opción A: INSERT ... ON CONFLICT
 * DO NOTHING, DELETE que tolera cero filas y lectura final sin estado cacheado de JPA).
 * Las ráfagas en paralelo verifican el resultado; los casos de conflicto lo fuerzan y observan en
 * PostgreSQL que la sentencia del pedido queda efectivamente bloqueada por otra transacción.
 */
class UserRoleConcurrencyTest extends AbstractIntegrationTest {

    private static final int PARALLEL_REQUESTS = 8;
    private static final long TIMEOUT_SECONDS = 30;
    private static final long LOCK_WAIT_SECONDS = 10;
    private static final long POLL_INTERVAL_MILLIS = 20;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper objectMapper;

    private ExecutorService pool;
    private UUID clientId;
    private String adminToken;

    @BeforeEach
    void setUp() {
        pool = Executors.newFixedThreadPool(PARALLEL_REQUESTS);
        userRepository.deleteAll();
        User client = new User("cliente@example.test", passwordEncoder.encode("clave-segura"));
        client.addRole(new UserRole(client, "CLIENTE"));
        userRepository.saveAndFlush(client);
        clientId = client.getId();
        adminToken = TestJwt.valid(UUID.randomUUID().toString(), "ADMINISTRADOR");
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /**
     * Ráfaga de PUT lanzados en paralelo. Verifica el resultado observable (todos 200, una sola fila),
     * pero no garantiza que dos transacciones lleguen a chocar; el conflicto se fuerza y se observa en
     * {@link #putBloqueadoPorInsertNoConfirmadoResponde200AlConfirmarse()}.
     */
    @Test
    void putsEnParaleloResponden200YDejanUnaSolaFila() throws Exception {
        List<MvcResult> results = runSimultaneously(HttpMethod.PUT);

        for (MvcResult result : results) {
            assertRoles(result, "CLIENTE", "EVENT_OWNER");
        }
        assertThat(countRole("EVENT_OWNER")).isEqualTo(1);
        assertThat(countRole("CLIENTE")).isEqualTo(1);
    }

    /**
     * Ráfaga de DELETE lanzados en paralelo. Verifica el resultado observable (todos 200, cero filas),
     * sin garantizar que dos transacciones lleguen a chocar; el conflicto se fuerza y se observa en
     * {@link #deleteBloqueadoPorBorradoNoConfirmadoResponde200AlConfirmarse()}.
     */
    @Test
    void deletesEnParaleloResponden200YNoDejanFilas() throws Exception {
        jdbcTemplate.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'EVENT_OWNER')", clientId);

        List<MvcResult> results = runSimultaneously(HttpMethod.DELETE);

        for (MvcResult result : results) {
            assertRoles(result, "CLIENTE");
        }
        assertThat(countRole("EVENT_OWNER")).isZero();
        assertThat(countRole("CLIENTE")).isEqualTo(1);
    }

    /**
     * Conflicto forzado y observado: otra transacción inserta EVENT_OWNER sin confirmar. Se verifica en
     * PostgreSQL (pg_stat_activity + pg_blocking_pids) que el INSERT ... ON CONFLICT del PUT queda en
     * espera de bloqueo detrás de esa transacción; al confirmarse, el PUT responde 200 sin error.
     */
    @Test
    void putBloqueadoPorInsertNoConfirmadoResponde200AlConfirmarse() throws Exception {
        HeldTransaction holder = holdTransaction("INSERT INTO user_roles (user_id, role) VALUES (?, 'EVENT_OWNER')");

        Future<MvcResult> put = pool.submit(() -> perform(HttpMethod.PUT));
        String blockedQuery = awaitStatementBlockedBy(holder.pid());
        assertThat(blockedQuery).containsIgnoringCase("INSERT INTO user_roles").containsIgnoringCase("ON CONFLICT");
        assertThat(put.isDone()).as("el PUT sigue en curso mientras su INSERT está bloqueado").isFalse();

        holder.commit();
        assertRoles(put.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "CLIENTE", "EVENT_OWNER");
        assertThat(countRole("EVENT_OWNER")).isEqualTo(1);
    }

    /**
     * Conflicto forzado y observado: otra transacción borra EVENT_OWNER sin confirmar. Se verifica en
     * PostgreSQL que el DELETE del pedido queda en espera de bloqueo detrás de esa transacción; al
     * confirmarse, borra cero filas y responde 200 sin error.
     */
    @Test
    void deleteBloqueadoPorBorradoNoConfirmadoResponde200AlConfirmarse() throws Exception {
        jdbcTemplate.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'EVENT_OWNER')", clientId);
        HeldTransaction holder = holdTransaction("DELETE FROM user_roles WHERE user_id = ? AND role = 'EVENT_OWNER'");

        Future<MvcResult> delete = pool.submit(() -> perform(HttpMethod.DELETE));
        String blockedQuery = awaitStatementBlockedBy(holder.pid());
        assertThat(blockedQuery).containsIgnoringCase("DELETE FROM user_roles");
        assertThat(delete.isDone()).as("el DELETE sigue en curso mientras está bloqueado").isFalse();

        holder.commit();
        assertRoles(delete.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "CLIENTE");
        assertThat(countRole("EVENT_OWNER")).isZero();
    }

    /** Transacción abierta en otro hilo, con el PID de su backend de PostgreSQL. */
    private record HeldTransaction(int pid, CountDownLatch release, Future<?> completion) {
        void commit() throws Exception {
            release.countDown();
            completion.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
    }

    /** Ejecuta {@code sql} en una transacción que queda abierta (sin confirmar) hasta {@code commit()}. */
    private HeldTransaction holdTransaction(String sql) throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CompletableFuture<Integer> pid = new CompletableFuture<>();
        CountDownLatch release = new CountDownLatch(1);
        Future<?> completion = pool.submit(() -> transaction.executeWithoutResult(status -> {
            Integer backendPid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
            jdbcTemplate.update(sql, clientId);
            pid.complete(backendPid);
            try {
                assertThat(release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
        }));
        return new HeldTransaction(pid.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), release, completion);
    }

    /**
     * Espera, con límite, a que PostgreSQL informe una sentencia en espera de bloqueo (wait_event_type
     * 'Lock') bloqueada por {@code holderPid}, y devuelve su texto. Falla si no ocurre dentro del límite.
     */
    private String awaitStatementBlockedBy(int holderPid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(LOCK_WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            List<String> blocked = jdbcTemplate.queryForList(
                    "SELECT query FROM pg_stat_activity "
                            + "WHERE wait_event_type = 'Lock' AND ? = ANY(pg_blocking_pids(pid))",
                    String.class, holderPid);
            if (!blocked.isEmpty()) {
                assertThat(blocked).hasSize(1);
                return blocked.get(0);
            }
            Thread.sleep(POLL_INTERVAL_MILLIS);
        }
        throw new AssertionError("Ninguna sentencia quedó bloqueada por el backend " + holderPid
                + " en " + LOCK_WAIT_SECONDS + " s");
    }

    private List<MvcResult> runSimultaneously(HttpMethod method) throws Exception {
        CountDownLatch ready = new CountDownLatch(PARALLEL_REQUESTS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        for (int i = 0; i < PARALLEL_REQUESTS; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return perform(method);
            }));
        }
        assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        List<MvcResult> results = new ArrayList<>();
        for (Future<MvcResult> future : futures) {
            results.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        return results;
    }

    private MvcResult perform(HttpMethod method) throws Exception {
        return mockMvc.perform(request(method, "/api/v1/users/{userId}/roles/EVENT_OWNER", clientId)
                .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(adminToken))).andReturn();
    }

    private void assertRoles(MvcResult result, String... roles) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.get("userId").asText()).isEqualTo(clientId.toString());
        List<String> actual = new ArrayList<>();
        body.get("roles").forEach(node -> actual.add(node.asText()));
        assertThat(actual).hasSize(roles.length).containsExactlyInAnyOrder(roles);
    }

    private int countRole(String role) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_roles WHERE user_id = ? AND role = ?", Integer.class, clientId, role);
        return count == null ? 0 : count;
    }
}
