package com.ticketera.eventos.web;

import com.ticketera.eventos.catalog.CatalogCacheSettings;
import com.ticketera.eventos.catalog.PublicCatalogReader;
import com.ticketera.eventos.catalog.CatalogInvalidationRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.domain.EventParticipant;
import com.ticketera.eventos.domain.EventZone;
import com.ticketera.eventos.domain.Participant;
import com.ticketera.eventos.persistence.EventParticipantRepository;
import com.ticketera.eventos.persistence.EventPublicationRepository;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.persistence.EventZoneRepository;
import com.ticketera.eventos.persistence.OutboxRepository;
import com.ticketera.eventos.persistence.ParticipantRepository;
import com.ticketera.eventos.service.EventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_PLAIN;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class EventRequestValidationTest {

    @Mock
    private EventRepository eventRepository;
    @Mock
    private ParticipantRepository participantRepository;
    @Mock
    private EventParticipantRepository eventParticipantRepository;
    @Mock
    private EventZoneRepository eventZoneRepository;
    @Mock
    private EventPublicationRepository eventPublicationRepository;
    @Mock
    private OutboxRepository outboxRepository;
    @Mock
    private CatalogInvalidationRecorder catalogInvalidationRecorder;
    @Mock
    private JwtTokenProvider jwtTokenProvider;

    private MockMvc mockMvc;
    private EventService eventService;

    @BeforeEach
    void setUp() {
        eventService = spy(new EventService(
                eventRepository, participantRepository, eventParticipantRepository, eventZoneRepository,
                eventPublicationRepository, outboxRepository, catalogInvalidationRecorder));
        mockMvc = MockMvcBuilders.standaloneSetup(
                new EventController(eventService,
                        new PublicCatalogReader(eventService,
                                new CatalogCacheSettings(false, java.time.Duration.ofMinutes(15)), null, null, null),
                        jwtTokenProvider, new ObjectMapper()))
                .build();
    }

    @Test
    void malformedAndMissingBodiesReturnContractErrorForCreateAndUpdate() throws Exception {
        for (String body : List.of("", "{", "null")) {
            assertInvalidRequest(post("/api/v1/events")
                    .contentType(APPLICATION_JSON)
                    .content(body));
            assertInvalidRequest(put("/api/v1/events/evt-1")
                    .contentType(APPLICATION_JSON)
                    .content(body));
        }

        verifyNoInteractions(eventRepository, participantRepository, eventPublicationRepository, outboxRepository,
                jwtTokenProvider);
    }

    @Test
    void unsupportedContentTypeIsRejectedForCreateAndUpdateWithoutCallingService() throws Exception {
        mockMvc.perform(post("/api/v1/events")
                        .contentType(TEXT_PLAIN)
                        .content(eventRequest(validZone("1.00"))))
                .andExpect(status().isUnsupportedMediaType());
        mockMvc.perform(put("/api/v1/events/evt-1")
                        .contentType(TEXT_PLAIN)
                        .content(eventRequest(validZone("1.00"))))
                .andExpect(status().isUnsupportedMediaType());

        verifyNoInteractions(eventService, eventRepository, participantRepository,
                eventPublicationRepository, outboxRepository, jwtTokenProvider);
    }

    @Test
    void nullZoneEntryReturnsContractErrorBeforeCreateOrUpdatePersistence() throws Exception {
        authenticateOwner();
        String body = eventRequest("[null]");

        assertInvalidRequest(post("/api/v1/events")
                .header("Authorization", "Bearer valid-token")
                .contentType(APPLICATION_JSON)
                .content(body));
        assertInvalidRequest(put("/api/v1/events/evt-1")
                .header("Authorization", "Bearer valid-token")
                .contentType(APPLICATION_JSON)
                .content(body));

        verifyNoInteractions(eventRepository, participantRepository, eventPublicationRepository, outboxRepository);
    }

    @Test
    void positivePriceThatRoundsToZeroReturnsContractErrorWithoutPersistence() throws Exception {
        authenticateOwner();
        when(eventRepository.findByEventIdForUpdate("evt-1"))
                .thenReturn(Optional.of(event("evt-1")));
        String body = eventRequest(validZone("0.004"));

        assertInvalidRequest(post("/api/v1/events")
                .header("Authorization", "Bearer valid-token")
                .contentType(APPLICATION_JSON)
                .content(body));
        assertInvalidRequest(put("/api/v1/events/evt-1")
                .header("Authorization", "Bearer valid-token")
                .contentType(APPLICATION_JSON)
                .content(body));

        verify(eventRepository, never()).saveAndFlush(any(Event.class));
        verifyNoInteractions(eventParticipantRepository, eventZoneRepository);
        verifyNoInteractions(participantRepository, eventPublicationRepository, outboxRepository);
    }

    @Test
    void positiveNormalizedPriceRemainsAcceptedOnCreateAndUpdate() throws Exception {
        authenticateOwner();
        when(eventRepository.findByEventIdForUpdate("evt-1"))
                .thenReturn(Optional.of(event("evt-1")));
        when(eventRepository.saveAndFlush(any(Event.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(APPLICATION_JSON)
                        .content(eventRequest(validZone("0.005"))))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/api/v1/events/evt-1")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(APPLICATION_JSON)
                        .content(eventRequest(validZone("0.005"))))
                .andExpect(status().isOk());

        ArgumentCaptor<EventZone> savedZones = ArgumentCaptor.forClass(EventZone.class);
        InOrder order = inOrder(eventRepository, eventParticipantRepository, eventZoneRepository);
        order.verify(eventRepository).saveAndFlush(any(Event.class));
        order.verify(eventZoneRepository).save(savedZones.capture());
        order.verify(eventRepository).saveAndFlush(any(Event.class));
        order.verify(eventParticipantRepository).deleteById_EventId("evt-1");
        order.verify(eventParticipantRepository).flush();
        order.verify(eventZoneRepository).findByEventId("evt-1");
        order.verify(eventZoneRepository).deleteAll(any());
        order.verify(eventZoneRepository).flush();
        order.verify(eventZoneRepository).save(savedZones.capture());
        assertEquals(new BigDecimal("0.01"), savedZones.getAllValues().get(0).getPriceArs());
        assertEquals(new BigDecimal("0.01"), savedZones.getAllValues().get(1).getPriceArs());
    }

    @Test
    void updateReplacesParticipantsAndZonesAfterFlushingEvent() throws Exception {
        authenticateOwner();
        Event existing = event("evt-1");
        EventZone oldZone = new EventZone("evt-1", "PLATEA", "NUMBERED", new BigDecimal("10.00"));
        Participant participant = new Participant("Artista");
        when(eventRepository.findByEventIdForUpdate("evt-1")).thenReturn(Optional.of(existing));
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(participantRepository.findByNormalizedName("artista")).thenReturn(Optional.of(participant));
        when(eventZoneRepository.findByEventId("evt-1")).thenReturn(List.of(oldZone));

        String body = eventRequest("""
                [{"zoneId":"PLATEA","priceARS":"10.00","type":"NUMBERED","seatNumbers":[1,2]}]
                """).replace("\"participants\": []", "\"participants\": [\"Artista\"]");
        mockMvc.perform(put("/api/v1/events/evt-1")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<EventParticipant> savedParticipant = ArgumentCaptor.forClass(EventParticipant.class);
        ArgumentCaptor<EventZone> savedZone = ArgumentCaptor.forClass(EventZone.class);
        InOrder order = inOrder(eventRepository, eventParticipantRepository, eventZoneRepository);
        order.verify(eventRepository).saveAndFlush(existing);
        order.verify(eventParticipantRepository).deleteById_EventId("evt-1");
        order.verify(eventParticipantRepository).flush();
        order.verify(eventParticipantRepository).save(savedParticipant.capture());
        order.verify(eventZoneRepository).findByEventId("evt-1");
        order.verify(eventZoneRepository).deleteAll(List.of(oldZone));
        order.verify(eventZoneRepository).flush();
        order.verify(eventZoneRepository).save(savedZone.capture());
        assertEquals(participant.getId(), savedParticipant.getValue().getId().getParticipantId());
        assertEquals("evt-1", savedParticipant.getValue().getId().getEventId());
        assertEquals(List.of(1, 2), savedZone.getValue().getSeats().stream()
                .map(seat -> seat.getId().getSeatNumber()).sorted().toList());
    }

    @Test
    void createPersistsEventBeforeParticipantsAndNumberedZones() throws Exception {
        authenticateOwner();
        Participant participant = new Participant("Artista");
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(participantRepository.findByNormalizedName("artista")).thenReturn(Optional.of(participant));
        String body = eventRequest("""
                [{"zoneId":"PLATEA","priceARS":"10.00","type":"NUMBERED","seatNumbers":[1,2]}]
                """).replace("\"participants\": []", "\"participants\": [\"Artista\"]");

        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        ArgumentCaptor<Event> savedEvent = ArgumentCaptor.forClass(Event.class);
        ArgumentCaptor<EventParticipant> savedParticipant = ArgumentCaptor.forClass(EventParticipant.class);
        ArgumentCaptor<EventZone> savedZone = ArgumentCaptor.forClass(EventZone.class);
        InOrder order = inOrder(eventRepository, eventParticipantRepository, eventZoneRepository);
        order.verify(eventRepository).saveAndFlush(savedEvent.capture());
        order.verify(eventParticipantRepository).save(savedParticipant.capture());
        order.verify(eventZoneRepository).save(savedZone.capture());
        assertEquals(savedEvent.getValue().getEventId(), savedParticipant.getValue().getId().getEventId());
        assertEquals(savedEvent.getValue().getEventId(), savedZone.getValue().getEventId());
        assertEquals(List.of(1, 2), savedZone.getValue().getSeats().stream()
                .map(seat -> seat.getId().getSeatNumber()).sorted().toList());
    }

    @Test
    void persistenceFailureStillReturnsInternalError() throws Exception {
        authenticateOwner();
        when(eventRepository.saveAndFlush(any(Event.class))).thenThrow(new IllegalStateException("database failure"));

        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(APPLICATION_JSON)
                        .content(eventRequest(validZone("1.00"))))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("Error interno."))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    private void assertInvalidRequest(MockHttpServletRequestBuilder request) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("Solicitud inválida."))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    private void authenticateOwner() {
        when(jwtTokenProvider.extractUserId("valid-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("valid-token")).thenReturn(List.of("EVENT_OWNER"));
    }

    private String eventRequest(String zones) {
        return """
                {
                  "name": "Evento",
                  "description": "Descripción",
                  "type": "CONCIERTO",
                  "categoryId": "MUSICA",
                  "participants": [],
                  "startsAt": "2026-12-15T21:00:00-03:00",
                  "location": "Córdoba",
                  "zones": %s
                }
                """.formatted(zones);
    }

    private String validZone(String price) {
        return """
                [{"zoneId":"GENERAL","priceARS":"%s","type":"UNNUMBERED","capacity":100}]
                """.formatted(price);
    }

    private Event event(String eventId) {
        return new Event(eventId, "Evento", "Descripción", "CONCIERTO", "MUSICA",
                "Córdoba", OffsetDateTime.parse("2026-12-15T21:00:00-03:00"), "owner-1");
    }
}
