package com.ticketera.eventos.catalog;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prueba optativa de la propagación con PostgreSQL (ticketera_eventos_it) y un Redis 7
 * descartable en 127.0.0.1:6380. Requiere EVENTOS_IT_ENABLED=true y EVENTOS_REDIS_IT_ENABLED=true;
 * las variables no permiten elegir otros servidores. Solo escribe y borra claves eventos:catalog:*.
 * La caída de Redis se simula con un segundo cliente apuntado a un puerto cerrado.
 */
@EnabledIfEnvironmentVariable(named = "EVENTOS_IT_ENABLED", matches = "true")
@EnabledIfEnvironmentVariable(named = "EVENTOS_REDIS_IT_ENABLED", matches = "true")
@DataJpaTest(properties = {
        "spring.datasource.url=" + CatalogInvalidationPostgresTest.DATABASE_URL,
        "spring.flyway.url=" + CatalogInvalidationPostgresTest.DATABASE_URL,
        "spring.flyway.user=${spring.datasource.username}",
        "spring.flyway.password=${spring.datasource.password}"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({CatalogInvalidationRecorder.class, CatalogInvalidationOutboxStore.class})
class CatalogInvalidationRedisTest {

    private static final String KEY_PATTERN = "eventos:catalog:*";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private CatalogInvalidationRecorder recorder;
    @Autowired private CatalogInvalidationOutboxStore store;

    private TransactionTemplate tx;
    private LettuceConnectionFactory upFactory;
    private LettuceConnectionFactory downFactory;
    private StringRedisTemplate redis;
    private RedisCatalogCachePropagator upPropagator;
    private RedisCatalogCachePropagator downPropagator;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        jdbc.execute("TRUNCATE catalog_invalidation_outbox");
        jdbc.update("UPDATE catalog_generation SET generation = 0 WHERE id = 1");

        upFactory = factory(6380);
        downFactory = factory(closedPort());
        redis = new StringRedisTemplate(upFactory);
        clearCatalogKeys();
        upPropagator = new RedisCatalogCachePropagator(redis);
        downPropagator = new RedisCatalogCachePropagator(new StringRedisTemplate(downFactory));
    }

    @AfterEach
    void tearDown() {
        clearCatalogKeys();
        upFactory.destroy();
        downFactory.destroy();
    }

    @Test
    void deliversPendingNotificationsAndRemovesEntriesOfOlderGenerations() {
        record(3);
        redis.opsForValue().set(CatalogCacheKeys.entryPrefix(1) + "list:1:20", "viejo");
        redis.opsForValue().set(CatalogCacheKeys.entryPrefix(2) + "detail:evt-1", "viejo");
        redis.opsForValue().set(CatalogCacheKeys.entryPrefix(3) + "list:1:20", "vigente");

        assertEquals(3, processor(upPropagator, Duration.ofSeconds(5)).processPending());

        assertEquals("3", redis.opsForValue().get(CatalogCacheKeys.GENERATION_KEY));
        assertEquals(Set.of(CatalogCacheKeys.GENERATION_KEY, CatalogCacheKeys.entryPrefix(3) + "list:1:20"),
                redis.keys(KEY_PATTERN));
        assertEquals(0, pendingCount());
        assertEquals(3, pgGeneration());
    }

    @Test
    void notificationsStayPendingWhileRedisIsDownAndAreDeliveredAfterRecovery() {
        record(2);

        assertEquals(0, processor(downPropagator, Duration.ZERO).processPending());

        assertEquals(2, pendingCount());
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT attempts, last_error FROM catalog_invalidation_outbox WHERE generation = 2");
        assertEquals(1, row.get("attempts"));
        assertEquals("RedisConnectionFailureException", row.get("last_error"));
        assertNull(redis.opsForValue().get(CatalogCacheKeys.GENERATION_KEY));

        assertEquals(2, processor(upPropagator, Duration.ZERO).processPending());

        assertEquals("2", redis.opsForValue().get(CatalogCacheKeys.GENERATION_KEY));
        assertEquals(0, pendingCount());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM catalog_invalidation_outbox WHERE last_error IS NOT NULL", Integer.class));
    }

    @Test
    void failedNotificationWaitsForItsRetryDelay() {
        record(1);

        processor(downPropagator, Duration.ofHours(1)).processPending();

        assertEquals(0, processor(upPropagator, Duration.ofHours(1)).processPending());
        assertEquals(1, pendingCount());
        assertNull(redis.opsForValue().get(CatalogCacheKeys.GENERATION_KEY));
    }

    @Test
    void outOfOrderAndRedeliveredNotificationsNeverMoveGenerationBack() {
        record(2);
        // Una instancia ya propagó una generación posterior antes que estas notificaciones.
        redis.opsForValue().set(CatalogCacheKeys.GENERATION_KEY, "10");
        redis.opsForValue().set(CatalogCacheKeys.entryPrefix(10) + "list:1:20", "vigente");

        CatalogInvalidationProcessor processor = processor(upPropagator, Duration.ZERO);
        assertEquals(2, processor.processPending());
        assertEquals("10", redis.opsForValue().get(CatalogCacheKeys.GENERATION_KEY));
        assertTrue(redis.hasKey(CatalogCacheKeys.entryPrefix(10) + "list:1:20"));

        // Reentrega: las filas vuelven a quedar pendientes, como tras una caída antes del marcado.
        jdbc.update("UPDATE catalog_invalidation_outbox SET processed_at = NULL");
        assertEquals(2, processor.processPending());
        assertEquals("10", redis.opsForValue().get(CatalogCacheKeys.GENERATION_KEY));

        assertEquals(10, upPropagator.propagate(7));
        assertEquals(10, upPropagator.propagate(10));
        assertEquals("10", redis.opsForValue().get(CatalogCacheKeys.GENERATION_KEY));
        // PostgreSQL sigue siendo la autoridad: la propagación nunca la modifica.
        assertEquals(2, pgGeneration());
    }

    @Test
    void lostRedisStateIsRebuiltByLaterNotificationsWithoutRegressing() {
        record(2);
        processor(upPropagator, Duration.ZERO).processPending();
        clearCatalogKeys(); // Redis reiniciado sin persistencia.

        record(1);
        assertEquals(1, processor(upPropagator, Duration.ZERO).processPending());
        assertEquals("3", redis.opsForValue().get(CatalogCacheKeys.GENERATION_KEY));

        jdbc.update("UPDATE catalog_invalidation_outbox SET processed_at = NULL WHERE generation = 1");
        processor(upPropagator, Duration.ZERO).processPending();
        assertEquals("3", redis.opsForValue().get(CatalogCacheKeys.GENERATION_KEY));
        assertFalse(redis.keys(KEY_PATTERN).isEmpty());
    }

    private CatalogInvalidationProcessor processor(CatalogCachePropagator propagator, Duration retryDelay) {
        return new CatalogInvalidationProcessor(store, propagator, transactionManager, 100, retryDelay);
    }

    private void record(int notifications) {
        for (int i = 0; i < notifications; i++) {
            tx.executeWithoutResult(status ->
                    recorder.record("evt-" + System.nanoTime(), CatalogInvalidationReason.DESCRIPTION_UPDATED));
        }
    }

    private int pendingCount() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM catalog_invalidation_outbox WHERE processed_at IS NULL", Integer.class);
    }

    private long pgGeneration() {
        return jdbc.queryForObject("SELECT generation FROM catalog_generation WHERE id = 1", Long.class);
    }

    private void clearCatalogKeys() {
        Set<String> keys = redis.keys(KEY_PATTERN);
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    private static LettuceConnectionFactory factory(int port) {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", port));
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }

    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
