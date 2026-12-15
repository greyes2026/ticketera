package com.ticketera.eventos.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.catalog.PublicCatalogCache.CachedEventDetail;
import com.ticketera.eventos.catalog.PublicCatalogCache.CachedEventPage;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.dto.CreateEventRequest;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.service.EventService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Prueba optativa de la caché del catálogo público con PostgreSQL (ticketera_eventos_it) y un
 * Redis 7 descartable en 127.0.0.1:6380. Requiere EVENTOS_IT_ENABLED=true y
 * EVENTOS_REDIS_IT_ENABLED=true; las variables no permiten elegir otros servidores. Confirma
 * transacciones reales, vacía las tablas de eventos de esa base y solo toca claves eventos:catalog:*.
 */
@EnabledIfEnvironmentVariable(named = "EVENTOS_IT_ENABLED", matches = "true")
@EnabledIfEnvironmentVariable(named = "EVENTOS_REDIS_IT_ENABLED", matches = "true")
@DataJpaTest(properties = {
        "spring.datasource.url=" + CatalogInvalidationPostgresTest.DATABASE_URL,
        "spring.flyway.url=" + CatalogInvalidationPostgresTest.DATABASE_URL,
        "spring.flyway.user=${spring.datasource.username}",
        "spring.flyway.password=${spring.datasource.password}",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=6380",
        "catalog.cache.detail-ttl=15m"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ImportAutoConfiguration({RedisAutoConfiguration.class, JacksonAutoConfiguration.class})
@Import({CatalogInvalidationRecorder.class, CatalogInvalidationOutboxStore.class, CatalogGenerationReader.class,
        PublicCatalogSnapshotLoader.class, PublicCatalogCache.class, PublicCatalogReader.class,
        CatalogCacheSettings.class, RedisCatalogCachePropagator.class, EventService.class})
class PublicCatalogCacheIntegrationTest {

    private static final ZoneOffset ART = ZoneOffset.ofHours(-3);
    private static final String OWNER = "owner-1";
    private static final List<String> OWNER_ROLES = List.of("EVENT_OWNER");
    private static final String KEY_PATTERN = "eventos:catalog:*";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private StringRedisTemplate redis;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PublicCatalogReader reader;
    @Autowired private PublicCatalogSnapshotLoader loader;
    @Autowired private CatalogCacheSettings settings;
    @Autowired private CatalogInvalidationOutboxStore outboxStore;
    @Autowired private RedisCatalogCachePropagator propagator;
    @Autowired private EventService eventService;
    @Autowired private EventRepository eventRepository;
    @MockitoSpyBean private CatalogGenerationReader generationReader;

    private TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        resetDatabase();
        clearCatalogKeys();
        clearInvocations(generationReader);
    }

    @AfterEach
    void tearDown() {
        Mockito.reset(generationReader);
        // Las transacciones se confirman: se limpia para no afectar a otras pruebas de la misma base.
        resetDatabase();
        clearCatalogKeys();
    }

    private void resetDatabase() {
        jdbc.execute("TRUNCATE catalog_invalidation_outbox, outbox, zone_seats, event_zones, "
                + "event_participants, participants, event_publications, events CASCADE");
        jdbc.update("UPDATE catalog_generation SET generation = 0 WHERE id = 1");
    }

    // --- Hit y miss ----------------------------------------------------------------------

    @Test
    void listingMissStoresTwoMinuteEntryAndHitReadsOnlyGeneration() throws Exception {
        insertEvent("evt-a", "PUBLICADO", inDays(2), "Descripción A");
        insertEvent("evt-b", "PUBLICADO", inDays(1), "Descripción B");
        insertEvent("evt-borrador", "BORRADOR", inDays(1), "Borrador");

        Page<EventResponse> miss = reader.listEvents(1, 10, null, null);
        String key = CatalogCacheKeys.listKey(0, 1, 10);
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        assertTrue(ttl != null && ttl > 110 && ttl <= 120, "TTL del listado: " + ttl);

        Statistics statistics = statistics();
        clearInvocations(generationReader);
        Page<EventResponse> hit = reader.listEvents(1, 10, null, List.of("CLIENTE"));

        assertEquals(0, statistics.getQueryExecutionCount(), "el hit no debe consultar eventos");
        verify(generationReader, times(1)).current();
        assertEquals(List.of("evt-b", "evt-a"), ids(hit));
        assertEquals(json(miss.getContent()), json(hit.getContent()));
        assertEquals(miss.getTotalElements(), hit.getTotalElements());
        assertEquals(miss.getTotalPages(), hit.getTotalPages());
        // Mismo contenido que el flujo vigente sin caché.
        assertEquals(json(eventService.listEvents(1, 10, null, null).getContent()), json(hit.getContent()));
    }

    @Test
    void detailMissStoresFifteenMinuteEntryAndHitReadsOnlyGeneration() throws Exception {
        insertEvent("evt-a", "PUBLICADO", inDays(2), "Descripción A");

        EventResponse miss = reader.getEventDetail("evt-a", null, null);
        Long ttl = redis.getExpire(CatalogCacheKeys.detailKey(0, "evt-a"), TimeUnit.SECONDS);
        assertTrue(ttl != null && ttl > 890 && ttl <= 900, "TTL del detalle: " + ttl);

        Statistics statistics = statistics();
        clearInvocations(generationReader);
        EventResponse hit = reader.getEventDetail("evt-a", "client-1", List.of("CLIENTE"));

        assertEquals(0, statistics.getQueryExecutionCount() + statistics.getEntityLoadCount());
        verify(generationReader, times(1)).current();
        assertEquals(json(miss), json(hit));
        assertEquals(json(eventService.getEventDetail("evt-a", null, null)), json(hit));
        String stored = redis.opsForValue().get(CatalogCacheKeys.detailKey(0, "evt-a"));
        for (String privateField : List.of("zones", "priceARS", "capacity", "seatNumbers", "configurationVersion")) {
            assertFalse(stored.contains(privateField), privateField);
        }
    }

    @Test
    void mutationIsVisibleOnNextReadWithoutWaitingForScheduler() {
        insertEvent("evt-a", "PUBLICADO", inDays(2), "Original");
        reader.listEvents(1, 10, null, null);
        reader.getEventDetail("evt-a", null, null);

        eventService.updateDescription("evt-a", "Cambiada", OWNER, OWNER_ROLES);

        // El scheduler no corrió: las entradas de la generación 0 siguen en Redis.
        assertTrue(redis.hasKey(CatalogCacheKeys.listKey(0, 1, 10)));
        assertEquals("Cambiada", reader.listEvents(1, 10, null, null).getContent().get(0).getDescription());
        assertEquals("Cambiada", reader.getEventDetail("evt-a", null, null).getDescription());
        assertTrue(redis.hasKey(CatalogCacheKeys.listKey(1, 1, 10)));
        assertTrue(redis.hasKey(CatalogCacheKeys.detailKey(1, "evt-a")));
    }

    // --- Commit concurrente coordinado -----------------------------------------------------

    @Test
    void listingMissStoresDataMatchingItsOwnGenerationDespiteConcurrentCommit() throws Exception {
        insertEvent("evt-a", "PUBLICADO", inDays(2), "Antes");

        CoordinatedRead read = pauseInsideSnapshot(() -> reader.listEvents(1, 10, null, null));
        eventService.updateDescription("evt-a", "Después", OWNER, OWNER_ROLES); // generación 0 -> 1
        @SuppressWarnings("unchecked")
        Page<EventResponse> result = (Page<EventResponse>) read.finish();

        // El snapshot es de la generación 0: devuelve y guarda "Antes" bajo la clave 0, nunca bajo la 1.
        assertEquals("Antes", result.getContent().get(0).getDescription());
        assertEquals("Antes", cachedPage(CatalogCacheKeys.listKey(0, 1, 10)).content().get(0).description());
        assertFalse(redis.hasKey(CatalogCacheKeys.listKey(1, 1, 10)));

        assertEquals("Después", reader.listEvents(1, 10, null, null).getContent().get(0).getDescription());
        assertEquals("Después", cachedPage(CatalogCacheKeys.listKey(1, 1, 10)).content().get(0).description());
    }

    @Test
    void detailMissStoresDataMatchingItsOwnGenerationDespiteConcurrentUnpublication() throws Exception {
        insertEvent("evt-a", "PUBLICADO", inDays(2), "Antes");

        CoordinatedRead read = pauseInsideSnapshot(() -> reader.getEventDetail("evt-a", null, null));
        tx.executeWithoutResult(status -> {
            // Despublicación con su invalidación, en una transacción como la de UnpublicationService.
            Event event = eventRepository.findByEventIdForUpdate("evt-a").orElseThrow();
            event.setStatus("BORRADOR");
            eventRepository.save(event);
            jdbc.queryForObject(CatalogInvalidationRecorder.INCREMENT_GENERATION_SQL, Long.class);
        });
        EventResponse result = (EventResponse) read.finish();

        assertEquals("PUBLICADO", result.getStatus());
        assertNotNull(redis.opsForValue().get(CatalogCacheKeys.detailKey(0, "evt-a")));
        assertThrows(EventNotFoundException.class, () -> reader.getEventDetail("evt-a", null, null));
        assertFalse(redis.hasKey(CatalogCacheKeys.detailKey(1, "evt-a")));
    }

    @Test
    void readCommittedWouldMixGenerationsWhichRepeatableReadPrevents() throws Exception {
        insertEvent("evt-a", "PUBLICADO", inDays(2), "Antes");
        // REPEATABLE READ: la generación no cambia dentro de la transacción y los datos son los de esa generación.
        assertEquals(new Observation(0, 0, "Antes"), observeWithConcurrentCommit(
                TransactionDefinition.ISOLATION_REPEATABLE_READ, "Después RR"));
        // Control: con READ COMMITTED el mismo intercalado mezcla la generación leída primero (1)
        // con datos de un commit posterior (2); por eso el snapshot usa REPEATABLE READ.
        assertEquals(new Observation(1, 2, "Después RC"), observeWithConcurrentCommit(
                TransactionDefinition.ISOLATION_READ_COMMITTED, "Después RC"));
    }

    @Test
    void concurrentReadersAndWritersNeverCacheDataUnderAnotherGeneration() throws Exception {
        for (int i = 0; i < 5; i++) {
            insertEvent("evt-" + i, "PUBLICADO", inDays(1 + i), "v0");
        }
        // generación -> (evento, descripción), registrada dentro de la transacción de cada escritura.
        Map<Long, String[]> writes = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int w = 1; w <= 10; w++) {
                String description = "v" + w;
                String eventId = "evt-" + (w % 5);
                futures.add(pool.submit(() -> tx.executeWithoutResult(status -> {
                    eventService.updateDescription(eventId, description, OWNER, OWNER_ROLES);
                    long generation = jdbc.queryForObject(CatalogGenerationReader.CURRENT_GENERATION_SQL, Long.class);
                    writes.put(generation, new String[] {eventId, description});
                })));
                for (int r = 0; r < 4; r++) {
                    futures.add(pool.submit(() -> reader.listEvents(1, 10, null, null)));
                    futures.add(pool.submit(() -> reader.getEventDetail(eventId, null, null)));
                }
            }
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        // Cada entrada guardada bajo la generación G debe coincidir con la historia de G: la
        // descripción que tenía cada evento cuando la generación valía G.
        assertEquals(Set.copyOf(LongStream.rangeClosed(1, 10).boxed().toList()), writes.keySet());
        Set<String> keys = redis.keys(CatalogCacheKeys.ENTRY_PATTERN);
        assertFalse(keys.isEmpty());
        for (String key : keys) {
            long generation = CatalogCacheKeys.generationOf(key).orElseThrow();
            if (key.contains(":list:")) {
                for (PublicEventView view : cachedPage(key).content()) {
                    assertEquals(expectedDescription(writes, view.eventId(), generation), view.description(), key);
                }
            } else {
                PublicEventView view = objectMapper.readValue(redis.opsForValue().get(key), CachedEventDetail.class).event();
                assertEquals(expectedDescription(writes, view.eventId(), generation), view.description(), key);
            }
        }
    }

    /** Descripción de un evento en la generación G: la de su última escritura con generación <= G. */
    private static String expectedDescription(Map<Long, String[]> writes, String eventId, long generation) {
        return writes.entrySet().stream()
                .filter(entry -> entry.getKey() <= generation && entry.getValue()[0].equals(eventId))
                .max(Map.Entry.comparingByKey())
                .map(entry -> entry.getValue()[1])
                .orElse("v0");
    }

    // --- Redis caído y recuperación --------------------------------------------------------

    @Test
    void redisDownAnswersFromPostgresWithFreshDataAndRecoveryIsProgressive() {
        insertEvent("evt-a", "PUBLICADO", inDays(2), "Original");
        insertEvent("evt-b", "PUBLICADO", inDays(3), "Otro");
        LettuceConnectionFactory down = factory(closedPort());
        try {
            PublicCatalogReader readerWithRedisDown = new PublicCatalogReader(eventService, settings, generationReader,
                    loader, new PublicCatalogCache(new StringRedisTemplate(down), objectMapper));

            assertEquals(2, readerWithRedisDown.listEvents(1, 10, null, null).getTotalElements());
            eventService.updateDescription("evt-a", "Cambiada", OWNER, OWNER_ROLES);
            assertEquals("Cambiada", readerWithRedisDown.getEventDetail("evt-a", null, null).getDescription());
            assertEquals("Cambiada", readerWithRedisDown.listEvents(1, 10, null, null).getContent().get(0).getDescription());
        } finally {
            down.destroy();
        }

        // Recuperación sin precarga: cada consulta crea solo su propia entrada.
        assertTrue(redis.keys(CatalogCacheKeys.ENTRY_PATTERN).isEmpty());
        reader.getEventDetail("evt-a", null, null);
        assertEquals(Set.of(CatalogCacheKeys.detailKey(1, "evt-a")), redis.keys(CatalogCacheKeys.ENTRY_PATTERN));
        reader.listEvents(1, 10, null, null);
        assertEquals(2, redis.keys(CatalogCacheKeys.ENTRY_PATTERN).size());
    }

    @Test
    void lateOrRedeliveredInvalidationsDoNotAffectReads() {
        insertEvent("evt-a", "PUBLICADO", inDays(2), "Original");
        reader.listEvents(1, 10, null, null);
        eventService.updateDescription("evt-a", "Cambiada", OWNER, OWNER_ROLES);
        assertEquals("Cambiada", reader.listEvents(1, 10, null, null).getContent().get(0).getDescription());

        // Propagación atrasada de la generación 1 y reentrega de una anterior.
        new CatalogInvalidationProcessor(outboxStore, propagator, transactionManager, 100, Duration.ZERO).processPending();
        propagator.propagate(0);

        assertFalse(redis.hasKey(CatalogCacheKeys.listKey(0, 1, 10)));
        assertTrue(redis.hasKey(CatalogCacheKeys.listKey(1, 1, 10)));
        assertEquals("Cambiada", reader.listEvents(1, 10, null, null).getContent().get(0).getDescription());
    }

    // --- Expiración y eventos iniciados -----------------------------------------------------

    @Test
    void startedEventStaysInCachedListingOnlyUntilEntryExpires() throws Exception {
        insertEvent("evt-pronto", "PUBLICADO", OffsetDateTime.now(ART).plusSeconds(2), "Pronto");
        insertEvent("evt-luego", "PUBLICADO", inDays(2), "Luego");
        assertEquals(List.of("evt-pronto", "evt-luego"), ids(reader.listEvents(1, 10, null, null)));

        Thread.sleep(2_500);
        assertEquals(List.of("evt-pronto", "evt-luego"), ids(reader.listEvents(1, 10, null, null)),
                "un hit dentro de la vigencia conserva el evento iniciado");

        // Vencimiento natural de la entrada (adelantado para la prueba); no se prorroga.
        redis.expire(CatalogCacheKeys.listKey(0, 1, 10), Duration.ofMillis(1));
        Thread.sleep(50);
        assertEquals(List.of("evt-luego"), ids(reader.listEvents(1, 10, null, null)));
        assertEquals(List.of("evt-luego"),
                cachedPage(CatalogCacheKeys.listKey(0, 1, 10)).content().stream().map(PublicEventView::eventId).toList());
    }

    @Test
    void publicDetailIsNotFoundFromStartsAtEvenOnHitAndIsNotCachedAgain() throws Exception {
        insertEvent("evt-pronto", "PUBLICADO", OffsetDateTime.now(ART).plusSeconds(2), "Pronto");
        reader.getEventDetail("evt-pronto", null, null);
        String key = CatalogCacheKeys.detailKey(0, "evt-pronto");
        assertTrue(redis.hasKey(key));

        Thread.sleep(2_500);
        assertThrows(EventNotFoundException.class, () -> reader.getEventDetail("evt-pronto", null, null));
        assertThrows(EventNotFoundException.class, () -> reader.getEventDetail("evt-pronto", "client-1", List.of("CLIENTE")));

        redis.delete(key); // entrada vencida
        assertThrows(EventNotFoundException.class, () -> reader.getEventDetail("evt-pronto", null, null));
        assertFalse(redis.hasKey(key));
    }

    // --- Aislamiento por rol ----------------------------------------------------------------

    @Test
    void ownerGetsPrivateViewEvenWithPublicEntryAndAfterStart() throws Exception {
        String eventId = createPublishedWithZones(OffsetDateTime.now(ART).plusSeconds(3));
        EventResponse publicView = reader.getEventDetail(eventId, "client-1", List.of("CLIENTE"));
        assertNull(publicView.getZones());
        assertTrue(redis.hasKey(CatalogCacheKeys.detailKey(0, eventId)));

        EventResponse ownerBefore = reader.getEventDetail(eventId, OWNER, OWNER_ROLES);
        assertEquals(json(eventService.getEventDetail(eventId, OWNER, OWNER_ROLES)), json(ownerBefore));
        assertEquals("GENERAL", ownerBefore.getZones().get(0).getZoneId());
        assertEquals(1, ownerBefore.getConfigurationVersion());

        Thread.sleep(3_500);
        assertTrue(redis.hasKey(CatalogCacheKeys.detailKey(0, eventId)), "la entrada pública sigue vigente");
        EventResponse ownerAfter = reader.getEventDetail(eventId, OWNER, OWNER_ROLES);
        assertEquals(json(eventService.getEventDetail(eventId, OWNER, OWNER_ROLES)), json(ownerAfter));
        assertNotNull(ownerAfter.getZones());
        assertThrows(EventNotFoundException.class, () -> reader.getEventDetail(eventId, "client-1", List.of("CLIENTE")));
    }

    @Test
    void privateListingsAndDetailsNeverCreateEntries() throws Exception {
        String eventId = createPublishedWithZones(inDays(2));
        insertEvent("evt-borrador", "BORRADOR", inDays(1), "Borrador");

        Page<EventResponse> admin = reader.listEvents(1, 10, "admin-1", List.of("ADMINISTRADOR"));
        Page<EventResponse> owner = reader.listEvents(1, 10, OWNER, OWNER_ROLES);
        EventResponse adminDetail = reader.getEventDetail(eventId, "admin-1", List.of("ADMINISTRADOR"));
        EventResponse ownerDetail = reader.getEventDetail(eventId, OWNER, OWNER_ROLES);

        assertEquals(2, admin.getTotalElements());
        assertTrue(ids(owner).contains("evt-borrador"));
        assertNotNull(adminDetail.getZones());
        assertNotNull(ownerDetail.getZones());
        assertTrue(redis.keys(CatalogCacheKeys.ENTRY_PATTERN).isEmpty());
        // Solo el detalle del dueño consulta la generación (lookup y snapshot), porque su propiedad
        // se conoce recién al leer el evento; aun así no guarda nada.
        verify(generationReader, times(2)).current();
    }

    @Test
    void disabledCacheUsesExistingFlowWithoutGenerationOrRedis() {
        insertEvent("evt-a", "PUBLICADO", inDays(2), "Original");
        PublicCatalogReader disabled = new PublicCatalogReader(eventService,
                new CatalogCacheSettings(false, Duration.ofMinutes(15)), generationReader, loader,
                new PublicCatalogCache(redis, objectMapper));

        assertEquals(1, disabled.listEvents(1, 10, null, null).getTotalElements());
        assertEquals("evt-a", disabled.getEventDetail("evt-a", null, null).getEventId());

        verify(generationReader, times(0)).current();
        assertTrue(redis.keys(KEY_PATTERN).isEmpty());
    }

    // --- Utilidades --------------------------------------------------------------------------

    private record Observation(long firstGeneration, long secondGeneration, String description) {
    }

    /** Lee generación, deja confirmar un cambio concurrente y vuelve a leer, con el aislamiento dado. */
    private Observation observeWithConcurrentCommit(int isolation, String newDescription) throws Exception {
        TransactionTemplate isolated = new TransactionTemplate(transactionManager);
        isolated.setIsolationLevel(isolation);
        isolated.setReadOnly(true);
        CountDownLatch generationRead = new CountDownLatch(1);
        CountDownLatch committed = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Observation> future = pool.submit(() -> isolated.execute(status -> {
                long first = jdbc.queryForObject(CatalogGenerationReader.CURRENT_GENERATION_SQL, Long.class);
                generationRead.countDown();
                await(committed);
                long second = jdbc.queryForObject(CatalogGenerationReader.CURRENT_GENERATION_SQL, Long.class);
                String description = jdbc.queryForObject(
                        "SELECT description FROM events WHERE event_id = 'evt-a'", String.class);
                return new Observation(first, second, description);
            }));
            assertTrue(generationRead.await(10, TimeUnit.SECONDS));
            eventService.updateDescription("evt-a", newDescription, OWNER, OWNER_ROLES);
            committed.countDown();
            return future.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    private interface Read {
        Object run();
    }

    private final class CoordinatedRead {
        private final Future<Object> future;
        private final CountDownLatch release;
        private final ExecutorService pool;

        private CoordinatedRead(Future<Object> future, CountDownLatch release, ExecutorService pool) {
            this.future = future;
            this.release = release;
            this.pool = pool;
        }

        Object finish() throws Exception {
            release.countDown();
            try {
                return future.get(10, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    /**
     * Ejecuta la lectura en otro hilo y la detiene justo después de leer la generación dentro
     * de la transacción del snapshot, hasta que el test confirme su commit concurrente.
     */
    private CoordinatedRead pauseInsideSnapshot(Read read) throws Exception {
        CountDownLatch paused = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Thread> readerThread = new AtomicReference<>();
        doAnswer(invocation -> {
            Object generation = invocation.callRealMethod();
            if (Thread.currentThread() == readerThread.get()
                    && TransactionSynchronizationManager.isActualTransactionActive()) {
                paused.countDown();
                await(release);
            }
            return generation;
        }).when(generationReader).current();

        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<Object> future = pool.submit(() -> {
            readerThread.set(Thread.currentThread());
            return read.run();
        });
        assertTrue(paused.await(10, TimeUnit.SECONDS), "la lectura no llegó al snapshot");
        return new CoordinatedRead(future, release, pool);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Statistics statistics() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        return statistics;
    }

    private CachedEventPage cachedPage(String key) throws Exception {
        return objectMapper.readValue(redis.opsForValue().get(key), CachedEventPage.class);
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private static List<String> ids(Page<EventResponse> page) {
        return page.getContent().stream().map(EventResponse::getEventId).toList();
    }

    private static OffsetDateTime inDays(int days) {
        return OffsetDateTime.now(ART).plusDays(days).truncatedTo(ChronoUnit.SECONDS);
    }

    private void insertEvent(String eventId, String status, OffsetDateTime startsAt, String description) {
        tx.executeWithoutResult(s -> {
            Event event = new Event(eventId, "Evento " + eventId, description, "CONCIERTO", "MUSICA",
                    "Córdoba", startsAt, OWNER);
            event.setStatus(status);
            event.setConfigurationVersion(1);
            eventRepository.save(event);
        });
    }

    private String createPublishedWithZones(OffsetDateTime startsAt) {
        CreateEventRequest request = new CreateEventRequest();
        request.setName("Con zonas");
        request.setDescription("Descripción");
        request.setType("CONCIERTO");
        request.setCategoryId("MUSICA");
        request.setLocation("Córdoba");
        request.setStartsAt(startsAt.truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        request.setParticipants(new ArrayList<>(List.of("Artista")));
        CreateEventRequest.ZoneRequest zone = new CreateEventRequest.ZoneRequest();
        zone.setZoneId("GENERAL");
        zone.setType("UNNUMBERED");
        zone.setPriceARS("800");
        zone.setCapacity(100);
        request.setZones(new ArrayList<>(List.of(zone)));
        String eventId = eventService.createEvent(request, OWNER).getEventId();
        // Publicación directa: el flujo real requiere a Ventas por RabbitMQ.
        jdbc.update("UPDATE events SET status = 'PUBLICADO', configuration_version = 1 WHERE event_id = ?", eventId);
        return eventId;
    }

    private void clearCatalogKeys() {
        Set<String> keys = redis.keys(KEY_PATTERN);
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    private static LettuceConnectionFactory factory(int port) {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", port));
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
