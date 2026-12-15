package com.ticketera.eventos.service;

import com.ticketera.eventos.catalog.CatalogInvalidationRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.domain.EventPublication;
import com.ticketera.eventos.domain.EventZone;
import com.ticketera.eventos.domain.Outbox;
import com.ticketera.eventos.domain.ZoneSeat;
import com.ticketera.eventos.dto.InitializationCommand;
import com.ticketera.eventos.dto.InitializationResult;
import com.ticketera.eventos.dto.PublicationAcceptedResponse;
import com.ticketera.eventos.dto.PublicationStatusResponse;
import com.ticketera.eventos.dto.SalesActivationResult;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.persistence.EventPublicationRepository;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.persistence.EventZoneRepository;
import com.ticketera.eventos.persistence.OutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventPublicationServiceTest {

    @Mock
    private EventRepository eventRepository;
    @Mock
    private EventZoneRepository eventZoneRepository;
    @Mock
    private EventPublicationRepository publicationRepository;
    @Mock
    private OutboxRepository outboxRepository;
    @Mock
    private CatalogInvalidationRecorder catalogInvalidationRecorder;

    private EventPublicationService service;

    @BeforeEach
    void setUp() {
        service = new EventPublicationService(
                eventRepository,
                eventZoneRepository,
                publicationRepository,
                outboxRepository,
                new ObjectMapper(),
                catalogInvalidationRecorder,
                java.time.Duration.ofSeconds(30),
                "inventory.initialize",
                "event.published",
                "events.dlq");
    }

    @Test
    void publishCreatesVersionZeroRetryAndInitializationOutboxAtomically() throws Exception {
        Event event = event("BORRADOR", null);
        OffsetDateTime previousUpdatedAt = OffsetDateTime.now().minusDays(1);
        event.setUpdatedAt(previousUpdatedAt);
        EventZone numberedZone = new EventZone(
                "evt-1", "PLATEA", "NUMBERED", new BigDecimal("45000.00"));
        numberedZone.getSeats().add(new ZoneSeat(numberedZone.getId(), 15));
        EventZone generalZone = new EventZone(
                "evt-1", "CAMPO", "UNNUMBERED", new BigDecimal("30000.00"));
        generalZone.setCapacity(500);
        when(eventZoneRepository.findByEventId("evt-1")).thenReturn(List.of(numberedZone, generalZone));
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc("evt-1", 1))
                .thenReturn(List.of());

        PublicationAcceptedResponse response =
                service.publish("evt-1", "owner-1", List.of("EVENT_OWNER"));

        ArgumentCaptor<EventPublication> publication = ArgumentCaptor.forClass(EventPublication.class);
        ArgumentCaptor<Outbox> outbox = ArgumentCaptor.forClass(Outbox.class);
        verify(publicationRepository).save(publication.capture());
        verify(outboxRepository).save(outbox.capture());

        assertEquals(1, event.getConfigurationVersion());
        assertEquals("PENDIENTE_PUBLICACION", event.getStatus());
        assertEquals(0, publication.getValue().getRetryNumber());
        assertTrue(publication.getValue().getAttemptId().startsWith("att-"));
        assertEquals("PENDIENTE_PUBLICACION", response.status());
        assertNull(response.attemptId());
        assertTrue(event.getUpdatedAt().isAfter(previousUpdatedAt));
        assertNotNull(publication.getValue().getUpdatedAt());

        InitializationCommand command = new ObjectMapper().readValue(
                outbox.getValue().getMessagePayload(), InitializationCommand.class);
        assertEquals("evt-1", command.eventId());
        assertEquals(1, command.configurationVersion());
        assertEquals(0, command.retryNumber());
        assertEquals(publication.getValue().getAttemptId(), command.attemptId());
        assertEquals("inventory.initialize", outbox.getValue().getRoutingKey());
        assertEquals(2, command.zones().size());
        assertEquals("45000.00", command.zones().get(0).priceARS());
        assertEquals(List.of(15), command.zones().get(0).seatNumbers());
        assertNull(command.zones().get(0).capacity());
        assertEquals(500, command.zones().get(1).capacity());
        assertNull(command.zones().get(1).seatNumbers());
    }

    @Test
    void successfulResultPublishesOnceAndDuplicateDoesNotRepeatNotification() {
        Event event = event("PENDIENTE_PUBLICACION", 1);
        EventPublication publication = publication(0, EventPublication.PENDING, "att-1");
        OffsetDateTime previousUpdatedAt = OffsetDateTime.now().minusDays(1);
        event.setUpdatedAt(previousUpdatedAt);
        publication.setUpdatedAt(previousUpdatedAt);
        mockCurrentPublication(event, publication);
        InitializationResult result = result("att-1", 0, "SUCCESS", null, null);

        service.processResult(result);

        assertEquals("PENDIENTE_PUBLICACION", event.getStatus());
        assertEquals("PENDING", event.getActivationStatus());
        assertNotNull(event.getActivationAttemptId());
        assertEquals(0, event.getActivationRetryNumber());
        assertEquals(EventPublication.SUCCESS, publication.getStatus());
        assertTrue(event.getUpdatedAt().isAfter(previousUpdatedAt));
        assertTrue(publication.getUpdatedAt().isAfter(previousUpdatedAt));

        // La inicialización exitosa encola event.published, pero no publica el evento.
        ArgumentCaptor<Outbox> activationOutbox = ArgumentCaptor.forClass(Outbox.class);
        verify(outboxRepository).save(activationOutbox.capture());
        assertEquals("event.published", activationOutbox.getValue().getRoutingKey());

        SalesActivationResult activationResult = new SalesActivationResult(
                "evt-1", 1, event.getActivationAttemptId(), "pub-1", 0,
                "SUCCESS", null, null);
        service.processActivationResult(activationResult);
        service.processActivationResult(activationResult);

        assertEquals("PUBLICADO", event.getStatus());
        assertEquals("SUCCESS", event.getActivationStatus());
        verify(eventRepository, times(2)).save(event);
        verify(outboxRepository, times(1)).save(any(Outbox.class));
    }

    @Test
    void permanentRejectionMovesToErrorWithoutRetryOrDlqAndCannotBeRetriedManually() {
        Event event = event("PENDIENTE_PUBLICACION", 1);
        EventPublication publication = publication(0, EventPublication.PENDING, "att-1");
        OffsetDateTime previousUpdatedAt = OffsetDateTime.now().minusDays(1);
        event.setUpdatedAt(previousUpdatedAt);
        publication.setUpdatedAt(previousUpdatedAt);
        mockCurrentPublication(event, publication);

        service.processResult(result("att-1", 0, "REJECTED", "INVALID_CONFIGURATION", "Oferta inválida"));

        assertEquals("ERROR_PUBLICACION", event.getStatus());
        assertEquals(EventPublication.REJECTED, publication.getStatus());
        assertTrue(event.getUpdatedAt().isAfter(previousUpdatedAt));
        assertTrue(publication.getUpdatedAt().isAfter(previousUpdatedAt));
        verify(publicationRepository, times(1)).save(publication);
        verifyNoInteractions(outboxRepository);

        when(publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc("evt-1", 1))
                .thenReturn(List.of(publication));
        assertThrows(EventStateConflictException.class,
                () -> service.retry("evt-1", "owner-1", List.of("EVENT_OWNER")));
    }

    @Test
    void technicalErrorAdvancesRetryOnceWithoutChangingAttemptId() {
        Event event = event("PENDIENTE_PUBLICACION", 1);
        EventPublication publication = publication(0, EventPublication.PENDING, "att-1");
        OffsetDateTime previousUpdatedAt = OffsetDateTime.now().minusDays(1);
        publication.setUpdatedAt(previousUpdatedAt);
        mockCurrentPublication(event, publication);

        InitializationResult result =
                result("att-1", 0, "TECHNICAL_ERROR", "PROCESSING_ERROR", "Error técnico");
        service.processResult(result);
        service.processResult(result);

        ArgumentCaptor<EventPublication> publicationCaptor =
                ArgumentCaptor.forClass(EventPublication.class);
        verify(publicationRepository, times(2)).save(publicationCaptor.capture());
        EventPublication nextRetry = publicationCaptor.getAllValues().get(1);
        assertEquals(EventPublication.TECHNICAL_ERROR, publication.getStatus());
        assertEquals(1, nextRetry.getRetryNumber());
        assertEquals("att-1", nextRetry.getAttemptId());
        assertEquals("pub-1", nextRetry.getCorrelationId());
        assertEquals("PENDIENTE_PUBLICACION", event.getStatus());
        assertTrue(publication.getUpdatedAt().isAfter(previousUpdatedAt));
        assertNotNull(nextRetry.getUpdatedAt());
        verify(outboxRepository, times(1)).save(any(Outbox.class));
    }

    @Test
    void lateSuccessFromCurrentAttemptAfterExhaustionIsAcceptedOnce() {
        Event event = event("ERROR_PUBLICACION", 1);
        EventPublication retryZero = publication(0, EventPublication.TIMEOUT, "att-1");
        EventPublication retryThree = publication(3, EventPublication.TIMEOUT, "att-1");
        List<EventPublication> records = List.of(
                retryThree,
                publication(2, EventPublication.TIMEOUT, "att-1"),
                publication(1, EventPublication.TIMEOUT, "att-1"),
                retryZero);
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber("evt-1", 1, "att-1", 0))
                .thenReturn(Optional.of(retryZero));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc("evt-1", 1))
                .thenReturn(records);

        InitializationResult result = result("att-1", 0, "SUCCESS", null, null);
        service.processResult(result);

        assertEquals("PENDIENTE_PUBLICACION", event.getStatus());
        assertEquals("PENDING", event.getActivationStatus());
        assertEquals(EventPublication.SUCCESS, retryZero.getStatus());
        assertNotNull(event.getActivationAttemptId());

        SalesActivationResult activationResult = new SalesActivationResult(
                "evt-1", 1, event.getActivationAttemptId(), "pub-1", 0,
                "SUCCESS", null, null);
        service.processActivationResult(activationResult);
        service.processActivationResult(activationResult);

        assertEquals("PUBLICADO", event.getStatus());
        assertEquals("SUCCESS", event.getActivationStatus());
        verify(outboxRepository, times(1)).save(any(Outbox.class));
    }

    @Test
    void resultFromReplacedManualAttemptIsIgnored() {
        Event event = event("PENDIENTE_PUBLICACION", 1);
        EventPublication currentAttempt = publication(0, EventPublication.PENDING, "att-current");
        EventPublication replacedAttempt = publication(3, EventPublication.TIMEOUT, "att-old");
        currentAttempt.setCreatedAt(OffsetDateTime.now());
        replacedAttempt.setCreatedAt(OffsetDateTime.now().minusSeconds(1));
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber(
                        "evt-1", 1, "att-old", 0))
                .thenReturn(Optional.of(publication(0, EventPublication.TIMEOUT, "att-old")));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc("evt-1", 1))
                .thenReturn(List.of(currentAttempt, replacedAttempt));

        service.processResult(result("att-old", 0, "SUCCESS", null, null));

        assertEquals("PENDIENTE_PUBLICACION", event.getStatus());
        verifyNoInteractions(outboxRepository);
    }

    @Test
    void timeoutOnRetryThreeMovesToErrorAndPersistsDlqCopy() throws Exception {
        Event event = event("PENDIENTE_PUBLICACION", 1);
        EventPublication retryThree = publication(3, EventPublication.PENDING, "att-1");
        OffsetDateTime previousUpdatedAt = OffsetDateTime.now().minusDays(1);
        event.setUpdatedAt(previousUpdatedAt);
        retryThree.setUpdatedAt(previousUpdatedAt);
        List<EventPublication> records = List.of(retryThree);
        InitializationCommand command = new InitializationCommand(
                "evt-1", 1, "att-1", "pub-1", 3,
                new InitializationCommand.EventData("Evento", "2026-12-15T21:00:00-03:00", "Córdoba"),
                List.of());
        Outbox sentCommand = outbox("inventory.initialize",
                new ObjectMapper().writeValueAsString(command));
        sentCommand.setPublished(true);
        sentCommand.setPublishedAt(OffsetDateTime.now().minusMinutes(1));

        when(outboxRepository
                .findByMessageTypeAndPublishedTrueAndPublishedAtBeforeOrderByPublishedAtAsc(
                        eq("inventory.initialize"), any(OffsetDateTime.class)))
                .thenReturn(List.of(sentCommand));
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc("evt-1", 1))
                .thenReturn(records);
        when(publicationRepository
                .findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber("evt-1", 1, "att-1", 3))
                .thenReturn(Optional.of(retryThree));
        when(outboxRepository
                .findByEventIdAndCorrelationIdAndMessageTypeOrderByCreatedAtDesc(
                        "evt-1", "pub-1", "inventory.initialize"))
                .thenReturn(List.of(sentCommand));

        assertEquals(1, service.processExpiredPublications());

        ArgumentCaptor<Outbox> captured = ArgumentCaptor.forClass(Outbox.class);
        verify(outboxRepository).save(captured.capture());
        assertEquals("ERROR_PUBLICACION", event.getStatus());
        assertEquals(EventPublication.TIMEOUT, retryThree.getStatus());
        assertTrue(event.getUpdatedAt().isAfter(previousUpdatedAt));
        assertTrue(retryThree.getUpdatedAt().isAfter(previousUpdatedAt));
        assertEquals("PUBLICATION_UNCONFIRMED", retryThree.getReason());
        assertEquals("publication.dlq", captured.getValue().getMessageType());
        assertEquals("events.dlq", captured.getValue().getRoutingKey());
        assertEquals(sentCommand.getMessagePayload(), captured.getValue().getMessagePayload());
    }

    @Test
    void manualRetryAfterTransientExhaustionUsesNewAttemptAndSameCorrelation() {
        Event event = event("ERROR_PUBLICACION", 1);
        OffsetDateTime previousUpdatedAt = OffsetDateTime.now().minusDays(1);
        event.setUpdatedAt(previousUpdatedAt);
        EventPublication retryThree = publication(3, EventPublication.TECHNICAL_ERROR, "att-1");
        retryThree.setReason("PROCESSING_ERROR");
        retryThree.setMessage("Error transitorio");
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc("evt-1", 1))
                .thenReturn(List.of(retryThree));

        PublicationAcceptedResponse response =
                service.retry("evt-1", "owner-1", List.of("EVENT_OWNER"));

        ArgumentCaptor<EventPublication> publication = ArgumentCaptor.forClass(EventPublication.class);
        verify(publicationRepository).save(publication.capture());
        assertNotEquals("att-1", response.attemptId());
        assertEquals(0, publication.getValue().getRetryNumber());
        assertEquals("att-1", retryThree.getAttemptId());
        assertEquals(retryThree.getCorrelationId(), publication.getValue().getCorrelationId());
        assertEquals("PENDIENTE_PUBLICACION", event.getStatus());
        assertTrue(event.getUpdatedAt().isAfter(previousUpdatedAt));
        assertNotNull(publication.getValue().getUpdatedAt());
    }

    @Test
    void administratorCanRetryAfterTransientExhaustion() {
        Event failedEvent = event("ERROR_PUBLICACION", 1);
        EventPublication exhausted = publication(3, EventPublication.TIMEOUT, "att-1");
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(failedEvent));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc("evt-1", 1))
                .thenReturn(List.of(exhausted));

        PublicationAcceptedResponse response =
                service.retry("evt-1", "admin-1", List.of("ADMINISTRADOR"));

        assertEquals("PENDIENTE_PUBLICACION", response.status());
        assertNotEquals("att-1", response.attemptId());
    }

    @Test
    void statusIsVersionNullForNeverPublishedDraftAndHidesUnauthorizedEvents() {
        Event draft = event("BORRADOR", null);
        when(eventRepository.findByEventId("evt-1")).thenReturn(Optional.of(draft));

        PublicationStatusResponse response =
                service.getStatus("evt-1", "owner-1", List.of("EVENT_OWNER"));

        assertNull(response.configurationVersion());
        assertEquals("BORRADOR", response.status());
        assertNull(response.reason());

        assertThrows(EventNotFoundException.class,
                () -> service.getStatus("evt-1", "other-user", List.of("EVENT_OWNER")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDIENTE_PUBLICACION", "PUBLICADO"})
    void statusReturnsCurrentVersionForPendingAndPublishedEvents(String status) {
        when(eventRepository.findByEventId("evt-1")).thenReturn(Optional.of(event(status, 2)));
        PublicationStatusResponse response =
                service.getStatus("evt-1", "owner-1", List.of("EVENT_OWNER"));
        assertEquals(status, response.status());
        assertEquals(2, response.configurationVersion());
        assertNull(response.reason());
        assertNull(response.message());
        verifyNoInteractions(publicationRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLICATION_UNCONFIRMED", "PROCESSING_ERROR"})
    void statusReturnsLatestFailureReason(String reason) {
        EventPublication failure = publication(3, EventPublication.TECHNICAL_ERROR, "att-1");
        failure.setReason(reason);
        failure.setMessage("Error de publicación");
        when(eventRepository.findByEventId("evt-1")).thenReturn(Optional.of(event("ERROR_PUBLICACION", 1)));
        when(publicationRepository.findByEventIdAndConfigurationVersionOrderByCreatedAtDesc("evt-1", 1))
                .thenReturn(List.of(failure));

        PublicationStatusResponse response =
                service.getStatus("evt-1", "admin-1", List.of("ADMINISTRADOR"));
        assertEquals("ERROR_PUBLICACION", response.status());
        assertEquals(1, response.configurationVersion());
        assertEquals(reason, response.reason());
        assertEquals("Error de publicación", response.message());
    }

    @Test
    void nonexistentEventStatusIsNotFound() {
        when(eventRepository.findByEventId("missing")).thenReturn(Optional.empty());
        assertThrows(EventNotFoundException.class,
                () -> service.getStatus("missing", "owner-1", List.of("EVENT_OWNER")));
    }

    private void mockCurrentPublication(Event event, EventPublication publication) {
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber(
                        "evt-1", 1, "att-1", publication.getRetryNumber()))
                .thenReturn(Optional.of(publication));
        when(publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc("evt-1", 1))
                .thenReturn(List.of(publication));
    }

    private Event event(String status, Integer version) {
        Event event = new Event(
                "evt-1", "Evento", "Descripción", "CONCIERTO", "MUSICA",
                "Córdoba", OffsetDateTime.parse("2026-12-15T21:00:00-03:00"), "owner-1");
        event.setStatus(status);
        event.setConfigurationVersion(version);
        return event;
    }

    private EventPublication publication(int retry, String status, String attemptId) {
        EventPublication publication = new EventPublication(
                "evt-1", 1, attemptId, "pub-1", retry, status);
        publication.setCreatedAt(OffsetDateTime.now().minusSeconds(10 - retry));
        return publication;
    }

    private InitializationResult result(
            String attemptId, int retry, String status, String reason, String message) {
        return new InitializationResult(
                "evt-1", 1, attemptId, "pub-1", retry, status, reason, message);
    }

    private Outbox outbox(String messageType, String payload) {
        return new Outbox("evt-1", "pub-1", messageType, "inventory.initialize", payload);
    }
}