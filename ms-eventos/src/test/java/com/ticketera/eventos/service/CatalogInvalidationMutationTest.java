package com.ticketera.eventos.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.catalog.CatalogInvalidationReason;
import com.ticketera.eventos.catalog.CatalogInvalidationRecorder;
import com.ticketera.eventos.client.SalesCloseClient;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.domain.EventPublication;
import com.ticketera.eventos.dto.CreateEventRequest;
import com.ticketera.eventos.dto.SalesActivationResult;
import com.ticketera.eventos.exception.SalesCloseException;
import com.ticketera.eventos.persistence.EventParticipantRepository;
import com.ticketera.eventos.persistence.EventPublicationRepository;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.persistence.EventZoneRepository;
import com.ticketera.eventos.persistence.OutboxRepository;
import com.ticketera.eventos.persistence.ParticipantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Puntos de mutación que deben, o no, registrar una invalidación del catálogo público (tarea 2.4). */
@ExtendWith(MockitoExtension.class)
class CatalogInvalidationMutationTest {

    private static final String EVENT_ID = "evt-1";
    private static final String OWNER = "owner-1";
    private static final List<String> OWNER_ROLES = List.of("EVENT_OWNER");

    @Mock private EventRepository eventRepository;
    @Mock private EventZoneRepository eventZoneRepository;
    @Mock private EventPublicationRepository publicationRepository;
    @Mock private OutboxRepository outboxRepository;
    @Mock private ParticipantRepository participantRepository;
    @Mock private EventParticipantRepository eventParticipantRepository;
    @Mock private SalesCloseClient salesCloseClient;
    @Mock private CatalogInvalidationRecorder recorder;

    private EventPublicationService publicationService;
    private UnpublicationService unpublicationService;
    private EventService eventService;

    @BeforeEach
    void setUp() {
        publicationService = new EventPublicationService(eventRepository, eventZoneRepository,
                publicationRepository, outboxRepository, new ObjectMapper(), recorder,
                Duration.ofSeconds(30), "inventory.initialize", "event.published", "events.dlq");
        unpublicationService = new UnpublicationService(eventRepository, salesCloseClient, recorder);
        eventService = new EventService(eventRepository, participantRepository, eventParticipantRepository,
                eventZoneRepository, publicationRepository, outboxRepository, recorder);
    }

    // --- Activación: única entrada al catálogo público -------------------------------------

    @Test
    void successfulActivationRecordsInvalidationAfterSavingPublishedEvent() {
        Event event = pendingActivation();
        stubActivationLookup(event);

        publicationService.processActivationResult(activation("SUCCESS", null));

        assertEquals("PUBLICADO", event.getStatus());
        InOrder order = inOrder(eventRepository, recorder);
        order.verify(eventRepository).save(event);
        order.verify(recorder).record(EVENT_ID, CatalogInvalidationReason.EVENT_PUBLISHED);
    }

    @Test
    void rejectedActivationDoesNotInvalidate() {
        Event event = pendingActivation();
        stubActivationLookup(event);

        publicationService.processActivationResult(activation("REJECTED", "SALES_REJECTED"));

        assertEquals("ERROR_PUBLICACION", event.getStatus());
        verifyNoInteractions(recorder);
    }

    @Test
    void redeliveredSuccessfulActivationInvalidatesOnlyOnce() {
        Event event = pendingActivation();
        stubActivationLookup(event);
        SalesActivationResult result = activation("SUCCESS", null);

        publicationService.processActivationResult(result);
        publicationService.processActivationResult(result);

        verify(recorder).record(EVENT_ID, CatalogInvalidationReason.EVENT_PUBLISHED);
        verify(eventRepository).save(event);
    }

    @Test
    void staleActivationDoesNotInvalidate() {
        Event event = pendingActivation();
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(event));

        publicationService.processActivationResult(new SalesActivationResult(
                EVENT_ID, 1, "act-anterior", "pub-1", 0, "SUCCESS", null, null));

        assertEquals("PENDIENTE_PUBLICACION", event.getStatus());
        verifyNoInteractions(recorder);
    }

    // --- Despublicación: única salida del catálogo público ---------------------------------

    @Test
    void confirmedUnpublicationRecordsInvalidationAfterSavingDraft() {
        Event event = event("PUBLICADO");
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(event));

        unpublicationService.persistUnpublication(EVENT_ID, OWNER, OWNER_ROLES, "PUBLICADO", 1);

        assertEquals("BORRADOR", event.getStatus());
        InOrder order = inOrder(eventRepository, recorder);
        order.verify(eventRepository).save(event);
        order.verify(recorder).record(EVENT_ID, CatalogInvalidationReason.EVENT_UNPUBLISHED);
    }

    @Test
    void repeatedOrConflictingUnpublicationDoesNotInvalidate() {
        Event draft = event("BORRADOR");
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(draft));
        assertThrows(SalesCloseException.class, () ->
                unpublicationService.persistUnpublication(EVENT_ID, OWNER, OWNER_ROLES, "PUBLICADO", 1));

        Event newerVersion = event("PUBLICADO");
        newerVersion.setConfigurationVersion(2);
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(newerVersion));
        assertThrows(SalesCloseException.class, () ->
                unpublicationService.persistUnpublication(EVENT_ID, OWNER, OWNER_ROLES, "PUBLICADO", 1));

        verifyNoInteractions(recorder);
    }

    @Test
    void unpublishingFromErrorDoesNotInvalidateBecauseEventWasNotPublic() {
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(event("ERROR_PUBLICACION")));

        unpublicationService.unpublishFromError(EVENT_ID, OWNER, OWNER_ROLES);

        verifyNoInteractions(recorder);
    }

    // --- Descripción -----------------------------------------------------------------------

    @Test
    void changedDescriptionOfPublishedEventInvalidatesAfterUpdate() {
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(event("PUBLICADO")));
        when(eventRepository.updateDescription(eq(EVENT_ID), eq("Nueva"), any())).thenReturn(1);

        eventService.updateDescription(EVENT_ID, "Nueva", OWNER, OWNER_ROLES);

        InOrder order = inOrder(eventRepository, recorder);
        order.verify(eventRepository).updateDescription(eq(EVENT_ID), eq("Nueva"), any());
        order.verify(recorder).record(EVENT_ID, CatalogInvalidationReason.DESCRIPTION_UPDATED);
    }

    @Test
    void changedDescriptionOfAlreadyStartedPublishedEventStillInvalidates() {
        Event started = event("PUBLICADO");
        started.setStartsAt(OffsetDateTime.now().minusMinutes(1));
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(started));
        when(eventRepository.updateDescription(eq(EVENT_ID), eq("Nueva"), any())).thenReturn(1);

        eventService.updateDescription(EVENT_ID, "Nueva", OWNER, OWNER_ROLES);

        verify(recorder).record(EVENT_ID, CatalogInvalidationReason.DESCRIPTION_UPDATED);
    }

    @Test
    void unchangedDescriptionKeepsEndpointBehaviorWithoutInvalidating() {
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(event("PUBLICADO")));
        when(eventRepository.updateDescription(eq(EVENT_ID), eq("Descripción"), any())).thenReturn(1);

        assertEquals("PUBLICADO",
                eventService.updateDescription(EVENT_ID, "Descripción", OWNER, OWNER_ROLES).getStatus());

        // El UPDATE se sigue ejecutando como antes; solo se omite la invalidación.
        verify(eventRepository).updateDescription(eq(EVENT_ID), eq("Descripción"), any());
        verifyNoInteractions(recorder);
    }

    @ParameterizedTest
    @ValueSource(strings = {"BORRADOR", "ERROR_PUBLICACION"})
    void changedDescriptionOutsidePublicCatalogDoesNotInvalidate(String status) {
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(event(status)));
        when(eventRepository.updateDescription(eq(EVENT_ID), eq("Nueva"), any())).thenReturn(1);

        eventService.updateDescription(EVENT_ID, "Nueva", OWNER, OWNER_ROLES);

        verifyNoInteractions(recorder);
    }

    @Test
    void failedDescriptionUpdateDoesNotInvalidate() {
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(event("PUBLICADO")));
        when(eventRepository.updateDescription(eq(EVENT_ID), eq("Nueva"), any())).thenReturn(0);

        assertThrows(IllegalStateException.class,
                () -> eventService.updateDescription(EVENT_ID, "Nueva", OWNER, OWNER_ROLES));

        verifyNoInteractions(recorder);
    }

    // --- Edición de borradores -------------------------------------------------------------

    @Test
    void editingStartsAtOfDraftDoesNotInvalidate() {
        Event draft = event("BORRADOR");
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(draft));
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CreateEventRequest request = draftRequest("2027-03-01T21:00:00-03:00");
        eventService.updateEvent(EVENT_ID, request, OWNER);

        assertEquals(OffsetDateTime.parse("2027-03-01T21:00:00-03:00"), draft.getStartsAt());
        verifyNoInteractions(recorder);
    }

    @Test
    void creatingDraftDoesNotInvalidate() {
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));

        eventService.createEvent(draftRequest("2027-03-01T21:00:00-03:00"), OWNER);

        verify(recorder, never()).record(anyString(), any());
    }

    private void stubActivationLookup(Event event) {
        when(eventRepository.findByEventIdForUpdate(EVENT_ID)).thenReturn(Optional.of(event));
        when(publicationRepository.findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(EVENT_ID, 1))
                .thenReturn(List.of(new EventPublication(EVENT_ID, 1, "att-1", "pub-1", 0, EventPublication.SUCCESS)));
    }

    private static SalesActivationResult activation(String status, String reason) {
        return new SalesActivationResult(EVENT_ID, 1, "act-1", "pub-1", 0, status, reason, null);
    }

    private static Event pendingActivation() {
        Event event = event("PENDIENTE_PUBLICACION");
        event.setActivationStatus("PENDING");
        event.setActivationAttemptId("act-1");
        event.setActivationRetryNumber(0);
        return event;
    }

    private static Event event(String status) {
        Event event = new Event(EVENT_ID, "Evento", "Descripción", "CONCIERTO", "MUSICA", "Córdoba",
                OffsetDateTime.now().plusDays(10), OWNER);
        event.setId(UUID.randomUUID());
        event.setStatus(status);
        event.setConfigurationVersion(1);
        return event;
    }

    private static CreateEventRequest draftRequest(String startsAt) {
        CreateEventRequest request = new CreateEventRequest();
        request.setName("Evento");
        request.setDescription("Descripción");
        request.setType("CONCIERTO");
        request.setCategoryId("MUSICA");
        request.setLocation("Córdoba");
        request.setStartsAt(startsAt);
        request.setParticipants(List.of());
        CreateEventRequest.ZoneRequest zone = new CreateEventRequest.ZoneRequest();
        zone.setZoneId("GENERAL");
        zone.setType("UNNUMBERED");
        zone.setPriceARS("800");
        zone.setCapacity(100);
        // Lista mutable: validateCreateEventRequest usa contains(null), que List.of rechaza.
        request.setZones(new ArrayList<>(List.of(zone)));
        return request;
    }
}
