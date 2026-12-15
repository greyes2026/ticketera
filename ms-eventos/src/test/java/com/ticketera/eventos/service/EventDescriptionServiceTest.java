package com.ticketera.eventos.service;

import com.ticketera.eventos.catalog.CatalogInvalidationRecorder;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.domain.EventZone;
import com.ticketera.eventos.domain.EventParticipant;
import com.ticketera.eventos.domain.Participant;
import com.ticketera.eventos.domain.ZoneSeat;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.exception.InvalidRequestException;
import com.ticketera.eventos.persistence.EventPublicationRepository;
import com.ticketera.eventos.persistence.EventParticipantRepository;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.persistence.EventZoneRepository;
import com.ticketera.eventos.persistence.OutboxRepository;
import com.ticketera.eventos.persistence.ParticipantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventDescriptionServiceTest {
    @Mock private EventRepository eventRepository;
    @Mock private ParticipantRepository participantRepository;
    @Mock private EventParticipantRepository eventParticipantRepository;
    @Mock private EventZoneRepository eventZoneRepository;
    @Mock private EventPublicationRepository publicationRepository;
    @Mock private OutboxRepository outboxRepository;
    @Mock private CatalogInvalidationRecorder catalogInvalidationRecorder;

    private EventService service;

    @BeforeEach
    void setUp() {
        service = new EventService(eventRepository, participantRepository, eventParticipantRepository,
                eventZoneRepository, publicationRepository, outboxRepository, catalogInvalidationRecorder);
    }

    @ParameterizedTest
    @ValueSource(strings = {"BORRADOR", "PUBLICADO", "ERROR_PUBLICACION"})
    void updatesOnlyDescriptionForAllowedStates(String status) {
        Event event = event(status);
        EventZone zone = new EventZone("evt-1", "PLATEA", "NUMBERED", new BigDecimal("45000.00"));
        ZoneSeat seat = new ZoneSeat(zone.getId(), 15);
        zone.getSeats().add(seat);
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event));
        when(eventRepository.updateDescription(eq("evt-1"), eq("Nueva descripción"), any()))
                .thenReturn(1);

        EventResponse response = service.updateDescription(
                "evt-1", "Nueva descripción", "owner-1", List.of("EVENT_OWNER"));

        assertEquals("evt-1", response.getEventId());
        assertEquals(status, response.getStatus());
        assertEquals(status, event.getStatus());
        assertEquals(2, event.getConfigurationVersion());
        assertEquals("Evento", event.getName());
        assertEquals("CONCIERTO", event.getType());
        assertEquals("MUSICA", event.getCategoryId());
        assertEquals("Córdoba", event.getLocation());
        assertEquals("owner-1", event.getOwnerId());
        assertEquals(OffsetDateTime.parse("2026-12-15T21:00:00-03:00"), event.getStartsAt());
        assertEquals(new BigDecimal("45000.00"), zone.getPriceArs());
        assertEquals("NUMBERED", zone.getTicketType());
        assertTrue(zone.getSeats().contains(seat));
        verify(eventRepository).updateDescription(eq("evt-1"), eq("Nueva descripción"), any(OffsetDateTime.class));
        verify(eventRepository, never()).save(any());
        verifyNoInteractions(participantRepository, eventParticipantRepository, eventZoneRepository,
                publicationRepository, outboxRepository);
    }

    @Test
    void detailReadsParticipantsButOnlyExposesZonesToOwnerOrAdministrator() {
        Event event = event("PUBLICADO");
        event.setStartsAt(OffsetDateTime.now().plusDays(1));
        EventParticipant participant = new EventParticipant("evt-1", new Participant("Artista"));
        EventZone zone = new EventZone("evt-1", "PLATEA", "NUMBERED", new BigDecimal("45000.00"));
        zone.getSeats().add(new ZoneSeat(zone.getId(), 15));
        when(eventRepository.findByEventId("evt-1")).thenReturn(Optional.of(event));
        when(eventParticipantRepository.findById_EventId("evt-1")).thenReturn(List.of(participant));
        when(eventZoneRepository.findByEventId("evt-1")).thenReturn(List.of(zone));

        EventResponse publicResponse = service.getEventDetail("evt-1", null, List.of());
        assertEquals(List.of("Artista"), publicResponse.getParticipants());
        assertNull(publicResponse.getZones());
        assertNull(publicResponse.getConfigurationVersion());
        verifyNoInteractions(eventZoneRepository);

        EventResponse ownerResponse = service.getEventDetail("evt-1", "owner-1", List.of("EVENT_OWNER"));
        assertEquals(List.of("Artista"), ownerResponse.getParticipants());
        assertEquals(2, ownerResponse.getConfigurationVersion());
        assertEquals("PLATEA", ownerResponse.getZones().get(0).getZoneId());
        assertEquals(List.of(15), ownerResponse.getZones().get(0).getSeatNumbers());
        verify(eventZoneRepository).findByEventId("evt-1");
    }

    @Test
    void listingLoadsParticipantsWithoutExposingZones() {
        Event event = event("PUBLICADO");
        EventParticipant participant = new EventParticipant("evt-1", new Participant("Artista"));
        when(eventRepository.findPublicPublishedEvents(any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(event)));
        when(eventParticipantRepository.findById_EventId("evt-1")).thenReturn(List.of(participant));

        EventResponse response = service.listEvents(1, 10, null, List.of()).getContent().get(0);

        assertEquals(List.of("Artista"), response.getParticipants());
        assertNull(response.getZones());
        verifyNoInteractions(eventZoneRepository);
    }

    @Test
    void anonymousListingMapsFieldsRequiredByRecommendationsAndUsesOneBasedPaging() {
        when(eventRepository.findPublicPublishedEvents(any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(event("PUBLICADO"))));
        when(eventParticipantRepository.findById_EventId("evt-1"))
                .thenReturn(List.of(new EventParticipant("evt-1", new Participant("Artista"))));

        EventResponse response = service.listEvents(1, 10, null, null).getContent().get(0);

        assertEquals("evt-1", response.getEventId());
        assertEquals("Evento", response.getName());
        assertEquals("Descripción", response.getDescription());
        assertEquals("CONCIERTO", response.getType());
        assertEquals("MUSICA", response.getCategoryId());
        assertEquals(List.of("Artista"), response.getParticipants());
        assertEquals(OffsetDateTime.parse("2026-12-15T21:00:00-03:00"), OffsetDateTime.parse(response.getStartsAt()));
        assertEquals("Córdoba", response.getLocation());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(eventRepository).findPublicPublishedEvents(any(), pageable.capture());
        assertEquals(0, pageable.getValue().getPageNumber());
        assertEquals(10, pageable.getValue().getPageSize());
        assertEquals(Sort.by("startsAt").ascending(), pageable.getValue().getSort());
    }

    @Test
    void administratorCanUpdateAnotherOwnersEvent() {
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event("PUBLICADO")));
        when(eventRepository.updateDescription(eq("evt-1"), eq("Nueva"), any())).thenReturn(1);

        assertEquals("PUBLICADO", service.updateDescription(
                "evt-1", "Nueva", "admin-1", List.of("ADMINISTRADOR")).getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDIENTE_PUBLICACION", "FINALIZADO"})
    void incompatibleStatesDoNotUpdateDescription(String status) {
        Event event = event(status);
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event));

        assertThrows(EventStateConflictException.class,
                () -> service.updateDescription("evt-1", "Nueva", "owner-1", List.of("EVENT_OWNER")));
        assertEquals("Descripción", event.getDescription());
        assertEquals(status, event.getStatus());
        assertEquals(2, event.getConfigurationVersion());
        verify(eventRepository, never()).updateDescription(any(), any(), any());
    }

    @Test
    void missingAndInaccessibleEventsAreNotFound() {
        when(eventRepository.findByEventIdForUpdate("missing")).thenReturn(Optional.empty());
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event("PUBLICADO")));
        assertThrows(EventNotFoundException.class,
                () -> service.updateDescription("missing", "Nueva", "owner-1", List.of("EVENT_OWNER")));
        assertThrows(EventNotFoundException.class,
                () -> service.updateDescription("evt-1", "Nueva", "other", List.of("EVENT_OWNER")));
        verify(eventRepository, never()).updateDescription(any(), any(), any());
    }

    @Test
    void unsuccessfulUpdateDoesNotReturnSuccess() {
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(event("PUBLICADO")));
        when(eventRepository.updateDescription(eq("evt-1"), eq("Nueva"), any())).thenReturn(0);
        assertThrows(IllegalStateException.class,
                () -> service.updateDescription("evt-1", "Nueva", "owner-1", List.of("EVENT_OWNER")));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void invalidDescriptionIsRejected(String description) {
        assertThrows(InvalidRequestException.class,
                () -> service.updateDescription("evt-1", description, "owner-1", List.of("EVENT_OWNER")));
        verifyNoInteractions(eventRepository);
    }

    private Event event(String status) {
        Event event = new Event("evt-1", "Evento", "Descripción", "CONCIERTO", "MUSICA",
                "Córdoba", OffsetDateTime.parse("2026-12-15T21:00:00-03:00"), "owner-1");
        event.setStatus(status);
        event.setConfigurationVersion(2);
        return event;
    }
}
