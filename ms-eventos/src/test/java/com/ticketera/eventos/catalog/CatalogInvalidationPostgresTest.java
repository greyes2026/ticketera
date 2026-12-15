package com.ticketera.eventos.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.catalog.CatalogInvalidationOutboxStore.PendingInvalidation;
import com.ticketera.eventos.client.SalesCloseClient;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.domain.EventPublication;
import com.ticketera.eventos.dto.CreateEventRequest;
import com.ticketera.eventos.dto.SalesActivationResult;
import com.ticketera.eventos.exception.SalesCloseException;
import com.ticketera.eventos.persistence.EventPublicationRepository;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.service.EventPublicationService;
import com.ticketera.eventos.service.EventService;
import com.ticketera.eventos.service.UnpublicationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prueba optativa contra la base descartable ticketera_eventos_it, que debe existir previamente.
 * Se activa con EVENTOS_IT_ENABLED=true; la variable no permite elegir otra base. Confirma
 * transacciones reales, por lo que vacía las tablas de eventos de esa base antes de cada caso.
 */
@EnabledIfEnvironmentVariable(named = "EVENTOS_IT_ENABLED", matches = "true")
@DataJpaTest(properties = {
        "spring.datasource.url=" + CatalogInvalidationPostgresTest.DATABASE_URL,
        "spring.flyway.url=" + CatalogInvalidationPostgresTest.DATABASE_URL,
        "spring.flyway.user=${spring.datasource.username}",
        "spring.flyway.password=${spring.datasource.password}"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({CatalogInvalidationRecorder.class, CatalogInvalidationOutboxStore.class, EventService.class,
        UnpublicationService.class, EventPublicationService.class,
        CatalogInvalidationPostgresTest.Config.class})
class CatalogInvalidationPostgresTest {

    static final String DATABASE_URL = "jdbc:postgresql://localhost:5432/ticketera_eventos_it";
    private static final String OWNER = "owner-1";
    private static final List<String> OWNER_ROLES = List.of("EVENT_OWNER");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private CatalogInvalidationRecorder recorder;
    @Autowired private CatalogInvalidationOutboxStore store;
    @Autowired private EventService eventService;
    @Autowired private UnpublicationService unpublicationService;
    @Autowired private EventPublicationService publicationService;
    @Autowired private EventRepository eventRepository;
    @Autowired private EventPublicationRepository publicationRepository;
    @MockitoBean private SalesCloseClient salesCloseClient;

    private TransactionTemplate tx;

    @TestConfiguration
    static class Config {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }

    @BeforeEach
    void cleanDatabase() {
        tx = new TransactionTemplate(transactionManager);
        jdbc.execute("TRUNCATE catalog_invalidation_outbox, outbox, zone_seats, event_zones, "
                + "event_participants, participants, event_publications, events CASCADE");
        jdbc.update("UPDATE catalog_generation SET generation = 0 WHERE id = 1");
    }

    @Test
    void committedDescriptionChangeOfPublishedEventIncrementsGenerationAndRecordsNotification() {
        insertEvent("evt-pub", "PUBLICADO", OffsetDateTime.now().plusDays(5));

        eventService.updateDescription("evt-pub", "Nueva", OWNER, OWNER_ROLES);

        assertEquals("Nueva", description("evt-pub"));
        assertEquals(1, generation());
        List<Map<String, Object>> rows = notifications();
        assertEquals(1, rows.size());
        assertEquals(1L, rows.get(0).get("generation"));
        assertEquals("evt-pub", rows.get(0).get("event_id"));
        assertEquals("DESCRIPTION_UPDATED", rows.get(0).get("reason"));
        assertNull(rows.get(0).get("processed_at"));
    }

    @Test
    void startedPublishedEventStillInvalidatesWhileUnchangedDescriptionDoesNot() {
        insertEvent("evt-iniciado", "PUBLICADO", OffsetDateTime.now().minusMinutes(1));

        eventService.updateDescription("evt-iniciado", "Nueva", OWNER, OWNER_ROLES);
        eventService.updateDescription("evt-iniciado", "Nueva", OWNER, OWNER_ROLES);

        assertEquals(1, generation());
        assertEquals(1, notifications().size());
    }

    @Test
    void rollbackOfMutationDiscardsGenerationAndNotification() {
        insertEvent("evt-pub", "PUBLICADO", OffsetDateTime.now().plusDays(5));

        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            eventService.updateDescription("evt-pub", "Nueva", OWNER, OWNER_ROLES);
            throw new IllegalStateException("fallo posterior en la misma transacción");
        }));

        assertEquals("Descripción", description("evt-pub"));
        assertEquals(0, generation());
        assertTrue(notifications().isEmpty());
    }

    @Test
    void failureToRecordNotificationRollsBackTheMutation() {
        insertEvent("evt-pub", "PUBLICADO", OffsetDateTime.now().plusDays(5));
        // Una fila con la generación 1 provoca un conflicto al registrar la notificación.
        jdbc.update("INSERT INTO catalog_invalidation_outbox (generation, event_id, reason, processed_at) "
                + "VALUES (1, 'otro', 'DESCRIPTION_UPDATED', CURRENT_TIMESTAMP)");

        assertThrows(DuplicateKeyException.class,
                () -> eventService.updateDescription("evt-pub", "Nueva", OWNER, OWNER_ROLES));

        assertEquals("Descripción", description("evt-pub"));
        assertEquals(0, generation());
        assertEquals(1, notifications().size());
    }

    @Test
    void recorderRequiresTheCallerTransaction() {
        assertThrows(IllegalTransactionStateException.class,
                () -> recorder.record("evt-1", CatalogInvalidationReason.DESCRIPTION_UPDATED));
        assertEquals(0, generation());
    }

    @Test
    void concurrentMutationsOfDistinctEventsNeverLoseIncrements() throws Exception {
        int events = 40;
        for (int i = 0; i < events; i++) {
            insertEvent("evt-" + i, "PUBLICADO", OffsetDateTime.now().plusDays(5));
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < events; i++) {
                String eventId = "evt-" + i;
                futures.add(pool.submit(() -> {
                    start.await();
                    eventService.updateDescription(eventId, "Nueva " + eventId, OWNER, OWNER_ROLES);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(events, generation());
        List<Long> generations = jdbc.queryForList(
                "SELECT generation FROM catalog_invalidation_outbox ORDER BY generation", Long.class);
        assertEquals(LongStream.rangeClosed(1, events).boxed().toList(), generations);
        assertEquals(events, jdbc.queryForObject(
                "SELECT COUNT(DISTINCT event_id) FROM catalog_invalidation_outbox", Integer.class));
    }

    @Test
    void redeliveredActivationPublishesAndInvalidatesOnlyOnce() {
        tx.executeWithoutResult(status -> {
            Event event = newEvent("evt-act", "PENDIENTE_PUBLICACION", OffsetDateTime.now().plusDays(5));
            event.setActivationStatus("PENDING");
            event.setActivationAttemptId("act-1");
            event.setActivationRetryNumber(0);
            eventRepository.save(event);
            publicationRepository.save(new EventPublication(
                    "evt-act", 1, "att-1", "pub-1", 0, EventPublication.SUCCESS));
        });
        SalesActivationResult result = new SalesActivationResult(
                "evt-act", 1, "act-1", "pub-1", 0, "SUCCESS", null, null);

        publicationService.processActivationResult(result);
        publicationService.processActivationResult(result);

        assertEquals("PUBLICADO", status("evt-act"));
        assertEquals(1, generation());
        List<Map<String, Object>> rows = notifications();
        assertEquals(1, rows.size());
        assertEquals("EVENT_PUBLISHED", rows.get(0).get("reason"));
        // La activación no agrega mensajes a la outbox de RabbitMQ.
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class));
    }

    @Test
    void confirmedUnpublicationInvalidatesOnceAndRepeatedAttemptDoesNot() {
        insertEvent("evt-pub", "PUBLICADO", OffsetDateTime.now().plusDays(5));

        unpublicationService.persistUnpublication("evt-pub", OWNER, OWNER_ROLES, "PUBLICADO", 1);
        assertThrows(SalesCloseException.class, () ->
                unpublicationService.persistUnpublication("evt-pub", OWNER, OWNER_ROLES, "PUBLICADO", 1));

        assertEquals("BORRADOR", status("evt-pub"));
        assertEquals(1, generation());
        assertEquals("EVENT_UNPUBLISHED", notifications().get(0).get("reason"));
    }

    @Test
    void editingStartsAtOfDraftDoesNotInvalidateCatalog() {
        String eventId = eventService.createEvent(draftRequest("2027-03-01T21:00:00-03:00"), OWNER).getEventId();

        eventService.updateEvent(eventId, draftRequest("2027-04-01T21:00:00-03:00"), OWNER);

        assertEquals(OffsetDateTime.parse("2027-04-01T21:00:00-03:00").toInstant(),
                jdbc.queryForObject("SELECT starts_at FROM events WHERE event_id = ?",
                        OffsetDateTime.class, eventId).toInstant());
        assertEquals(0, generation());
        assertTrue(notifications().isEmpty());
    }

    @Test
    void pendingRowsAreLockedForOneProcessorAndRetriedOnlyWhenDue() throws Exception {
        tx.executeWithoutResult(status -> {
            recorder.record("evt-1", CatalogInvalidationReason.DESCRIPTION_UPDATED);
            recorder.record("evt-2", CatalogInvalidationReason.DESCRIPTION_UPDATED);
        });

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> holder = pool.submit(() -> tx.execute(status -> {
                int size = store.lockPending(10).size();
                locked.countDown();
                await(release);
                return size;
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS));
            // SKIP LOCKED: un segundo procesador no recibe las filas tomadas por el primero.
            assertEquals(0, tx.execute(status -> store.lockPending(10)).size());
            release.countDown();
            assertEquals(2, holder.get(10, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        List<PendingInvalidation> pending = tx.execute(status -> store.lockPending(10));
        tx.executeWithoutResult(status -> store.markFailed(
                List.of(pending.get(0).id()), Duration.ofHours(1), "RedisConnectionFailureException"));
        tx.executeWithoutResult(status -> store.markProcessed(List.of(pending.get(1).id())));

        assertTrue(tx.execute(status -> store.lockPending(10)).isEmpty());
        Map<String, Object> failed = jdbc.queryForMap(
                "SELECT attempts, last_error, processed_at FROM catalog_invalidation_outbox WHERE id = ?",
                pending.get(0).id());
        assertEquals(1, failed.get("attempts"));
        assertEquals("RedisConnectionFailureException", failed.get("last_error"));
        assertNull(failed.get("processed_at"));
        assertNotNull(jdbc.queryForObject("SELECT processed_at FROM catalog_invalidation_outbox WHERE id = ?",
                OffsetDateTime.class, pending.get(1).id()));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void insertEvent(String eventId, String status, OffsetDateTime startsAt) {
        tx.executeWithoutResult(s -> eventRepository.save(newEvent(eventId, status, startsAt)));
    }

    private static Event newEvent(String eventId, String status, OffsetDateTime startsAt) {
        Event event = new Event(eventId, "Evento", "Descripción", "CONCIERTO", "MUSICA", "Córdoba",
                startsAt, OWNER);
        event.setStatus(status);
        event.setConfigurationVersion(1);
        return event;
    }

    private long generation() {
        return jdbc.queryForObject("SELECT generation FROM catalog_generation WHERE id = 1", Long.class);
    }

    private List<Map<String, Object>> notifications() {
        return jdbc.queryForList("SELECT * FROM catalog_invalidation_outbox ORDER BY generation");
    }

    private String description(String eventId) {
        return jdbc.queryForObject("SELECT description FROM events WHERE event_id = ?", String.class, eventId);
    }

    private String status(String eventId) {
        return jdbc.queryForObject("SELECT status FROM events WHERE event_id = ?", String.class, eventId);
    }

    private static CreateEventRequest draftRequest(String startsAt) {
        CreateEventRequest request = new CreateEventRequest();
        request.setName("Evento");
        request.setDescription("Descripción");
        request.setType("CONCIERTO");
        request.setCategoryId("MUSICA");
        request.setLocation("Córdoba");
        request.setStartsAt(startsAt);
        request.setParticipants(new ArrayList<>());
        CreateEventRequest.ZoneRequest zone = new CreateEventRequest.ZoneRequest();
        zone.setZoneId("GENERAL");
        zone.setType("UNNUMBERED");
        zone.setPriceARS("800");
        zone.setCapacity(100);
        request.setZones(new ArrayList<>(List.of(zone)));
        return request;
    }
}
