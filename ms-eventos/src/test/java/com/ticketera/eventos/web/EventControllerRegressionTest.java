package com.ticketera.eventos.web;

import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.config.EventApiSecurityConfiguration;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.service.EventService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(EventController.class)
@Import(EventApiSecurityConfiguration.class)
class EventControllerRegressionTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventService eventService;
    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    void existingDraftCreationRouteStillAcceptsAnEventOwner() throws Exception {
        when(jwtTokenProvider.extractUserId("valid-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("valid-token")).thenReturn(List.of("EVENT_OWNER"));
        when(eventService.createEvent(any(), eq("owner-1")))
                .thenReturn(new EventResponse("evt-1", "BORRADOR"));

        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer valid-token")
                        .contentType("application/json")
                        .content("""
                                {
                                  "name": "Evento",
                                  "description": "Descripción",
                                  "type": "CONCIERTO",
                                  "categoryId": "MUSICA",
                                  "participants": [],
                                  "startsAt": "2026-12-15T21:00:00-03:00",
                                  "location": "Córdoba",
                                  "zones": []
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.eventId").value("evt-1"))
                .andExpect(jsonPath("$.status").value("BORRADOR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"EVENT_OWNER", "ADMINISTRADOR"})
    void descriptionUpdateReturnsOnlyIdentifierAndCurrentStatus(String role) throws Exception {
        when(jwtTokenProvider.extractUserId("valid-token")).thenReturn("user-1");
        when(jwtTokenProvider.extractRoles("valid-token")).thenReturn(List.of(role));
        when(eventService.updateDescription("evt-1", "Nueva", "user-1", List.of(role)))
                .thenReturn(new EventResponse("evt-1", "PUBLICADO"));

        mockMvc.perform(patch("/api/v1/events/evt-1/description")
                        .header("Authorization", "Bearer valid-token")
                        .contentType("application/json").content("{\"description\":\"Nueva\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value("evt-1"))
                .andExpect(jsonPath("$.status").value("PUBLICADO"))
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void clientCannotUpdateDescription() throws Exception {
        when(jwtTokenProvider.extractUserId("client-token")).thenReturn("client");
        when(jwtTokenProvider.extractRoles("client-token")).thenReturn(List.of("CLIENTE"));
        mockMvc.perform(patch("/api/v1/events/evt-1/description")
                        .header("Authorization", "Bearer client-token")
                        .contentType("application/json").content("{\"description\":\"Nueva\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(eventService);
    }

    @Test
    void anonymousAndInvalidTokensCannotUpdateDescription() throws Exception {
        when(jwtTokenProvider.extractUserId("invalid")).thenThrow(new IllegalArgumentException("Invalid JWT"));
        mockMvc.perform(patch("/api/v1/events/evt-1/description")
                        .contentType("application/json").content("{\"description\":\"Nueva\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mockMvc.perform(patch("/api/v1/events/evt-1/description")
                        .header("Authorization", "Bearer invalid")
                        .contentType("application/json").content("{\"description\":\"Nueva\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        verifyNoInteractions(eventService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "{\"description\":null}", "{\"description\":\"\"}",
            "{\"description\":\"   \"}", "{\"description\":123}", "{", "null"})
    void invalidDescriptionPayloadReturnsContractError(String body) throws Exception {
        when(jwtTokenProvider.extractUserId("valid-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("valid-token")).thenReturn(List.of("EVENT_OWNER"));
        mockMvc.perform(patch("/api/v1/events/evt-1/description")
                        .header("Authorization", "Bearer valid-token")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("Solicitud inválida."))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
        verifyNoInteractions(eventService);
    }

    @Test
    void missingOrInaccessibleEventReturnsNotFound() throws Exception {
        when(jwtTokenProvider.extractUserId("valid-token")).thenReturn("other");
        when(jwtTokenProvider.extractRoles("valid-token")).thenReturn(List.of("EVENT_OWNER"));
        when(eventService.updateDescription(any(), eq("Nueva"), eq("other"), eq(List.of("EVENT_OWNER"))))
                .thenThrow(new EventNotFoundException("Evento no encontrado."));
        for (String id : List.of("missing", "evt-1")) {
            mockMvc.perform(patch("/api/v1/events/{id}/description", id)
                            .header("Authorization", "Bearer valid-token")
                            .contentType("application/json").content("{\"description\":\"Nueva\"}"))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        }
    }

    @Test
    void incompatibleStateReturnsConflict() throws Exception {
        when(jwtTokenProvider.extractUserId("valid-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("valid-token")).thenReturn(List.of("EVENT_OWNER"));
        when(eventService.updateDescription("evt-1", "Nueva", "owner-1", List.of("EVENT_OWNER")))
                .thenThrow(new EventStateConflictException("Estado incompatible."));
        mockMvc.perform(patch("/api/v1/events/evt-1/description")
                        .header("Authorization", "Bearer valid-token")
                        .contentType("application/json").content("{\"description\":\"Nueva\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EVENT_STATE_CONFLICT"));
    }

    @Test
    void descriptionUpdateFailureReturnsContractInternalError() throws Exception {
        when(jwtTokenProvider.extractUserId("valid-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("valid-token")).thenReturn(List.of("EVENT_OWNER"));
        when(eventService.updateDescription("evt-1", "Nueva", "owner-1", List.of("EVENT_OWNER")))
                .thenThrow(new IllegalStateException("No se pudo actualizar la descripción del evento."));

        mockMvc.perform(patch("/api/v1/events/evt-1/description")
                        .header("Authorization", "Bearer valid-token")
                        .contentType("application/json").content("{\"description\":\"Nueva\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("Error interno."))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }
}
