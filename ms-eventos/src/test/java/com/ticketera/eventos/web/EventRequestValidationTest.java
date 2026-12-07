package com.ticketera.eventos.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.persistence.EventParticipantRepository;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.persistence.EventZoneRepository;
import com.ticketera.eventos.persistence.ParticipantRepository;
import com.ticketera.eventos.persistence.ZoneSeatRepository;
import com.ticketera.eventos.service.EventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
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
    private ZoneSeatRepository zoneSeatRepository;
    @Mock
    private JwtTokenProvider jwtTokenProvider;

    private MockMvc mockMvc;
    private EventService eventService;

    @BeforeEach
    void setUp() {
        eventService = spy(new EventService(
                eventRepository, participantRepository, eventParticipantRepository, eventZoneRepository, zoneSeatRepository));
        mockMvc = MockMvcBuilders.standaloneSetup(
                new EventController(eventService, jwtTokenProvider, new ObjectMapper()))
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

        verifyNoInteractions(eventRepository, participantRepository, eventParticipantRepository, eventZoneRepository, zoneSeatRepository,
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
                eventParticipantRepository, eventZoneRepository, zoneSeatRepository, jwtTokenProvider);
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

        verifyNoInteractions(eventRepository, participantRepository, eventParticipantRepository, eventZoneRepository, zoneSeatRepository);
    }

    @Test
    void invalidParticipantEntriesReturnContractErrorBeforeCreateOrUpdatePersistence() throws Exception {
        authenticateOwner();

        for (String participants : List.of("[null]", "[\"\"]", "[\"   \"]")) {
            String body = eventRequest(participants, validZone("1.00"));

            assertInvalidRequest(post("/api/v1/events")
                .header("Authorization", "Bearer valid-token")
                .contentType(APPLICATION_JSON)
                .content(body));

            assertInvalidRequest(put("/api/v1/events/evt-1")
                .header("Authorization", "Bearer valid-token")
                .contentType(APPLICATION_JSON)
                .content(body));
        }

        verifyNoInteractions(eventRepository, participantRepository,
            eventParticipantRepository, eventZoneRepository, zoneSeatRepository);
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

        verify(eventRepository, never()).save(any(Event.class));
        verify(eventRepository, never()).saveAndFlush(any(Event.class));
        verifyNoInteractions(participantRepository, eventParticipantRepository, eventZoneRepository, zoneSeatRepository);
    }

    @Test
    void positiveNormalizedPriceRemainsAcceptedOnCreateAndUpdate() throws Exception {
        authenticateOwner();
        when(eventRepository.findByEventIdForUpdate("evt-1"))
                .thenReturn(Optional.of(event("evt-1")));
        when(eventRepository.saveAndFlush(any(Event.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(eventRepository.save(any(Event.class)))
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

        verify(eventZoneRepository, org.mockito.Mockito.times(2)).saveAll(argThat(zones -> {
            var iterator = zones.iterator();
            return iterator.hasNext() && new BigDecimal("0.01").equals(iterator.next().getPriceArs())
                    && !iterator.hasNext();
        }));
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
        return eventRequest("[]", zones);
    }

    private String eventRequest(String participants, String zones) {
        return """
            {
              "name": "Evento",
              "description": "Descripción",
              "type": "CONCIERTO",
              "categoryId": "MUSICA",
              "participants": %s,
              "startsAt": "2026-12-15T21:00:00-03:00",
              "location": "Córdoba",
              "zones": %s
            }
            """.formatted(participants, zones);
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
