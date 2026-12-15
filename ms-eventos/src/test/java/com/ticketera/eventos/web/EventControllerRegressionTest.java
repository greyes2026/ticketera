package com.ticketera.eventos.web;

import com.ticketera.eventos.catalog.CatalogCacheSettings;
import com.ticketera.eventos.catalog.CatalogGenerationReader;
import com.ticketera.eventos.catalog.PublicCatalogCache;
import com.ticketera.eventos.catalog.PublicCatalogReader;
import com.ticketera.eventos.catalog.PublicCatalogSnapshotLoader;
import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.config.EventApiSecurityConfiguration;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.exception.InvalidRequestException;
import com.ticketera.eventos.service.EventService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = EventController.class, properties = "catalog.cache.enabled=false")
@Import({EventApiSecurityConfiguration.class, PublicCatalogReader.class, CatalogCacheSettings.class})
class EventControllerRegressionTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventService eventService;
    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;
    // Caché deshabilitada: los GET delegan en EventService como antes de la 2.5.
    @MockitoBean
    private CatalogGenerationReader catalogGenerationReader;
    @MockitoBean
    private PublicCatalogSnapshotLoader publicCatalogSnapshotLoader;
    @MockitoBean
    private PublicCatalogCache publicCatalogCache;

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

    @Test
    void anonymousListingExposesFieldsRequiredByRecommendations() throws Exception {
        EventResponse event = new EventResponse("evt-1", "PUBLICADO");
        event.setName("Evento");
        event.setDescription("Descripción");
        event.setType("CONCIERTO");
        event.setCategoryId("MUSICA");
        event.setParticipants(List.of("Artista"));
        event.setStartsAt("2027-01-15T20:30-03:00");
        event.setLocation("Salta");
        when(eventService.listEvents(2, 1, null, null))
                .thenReturn(new PageImpl<>(List.of(event), PageRequest.of(1, 1), 3));

        mockMvc.perform(get("/api/v1/events").param("page", "2").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].eventId").value("evt-1"))
                .andExpect(jsonPath("$.content[0].name").value("Evento"))
                .andExpect(jsonPath("$.content[0].description").value("Descripción"))
                .andExpect(jsonPath("$.content[0].type").value("CONCIERTO"))
                .andExpect(jsonPath("$.content[0].categoryId").value("MUSICA"))
                .andExpect(jsonPath("$.content[0].participants[0]").value("Artista"))
                .andExpect(jsonPath("$.content[0].startsAt").value("2027-01-15T20:30-03:00"))
                .andExpect(jsonPath("$.content[0].location").value("Salta"))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(3));
    }

    @Test
    void invalidListingPaginationReturnsBadRequest() throws Exception {
        when(eventService.listEvents(0, 10, null, null))
                .thenThrow(new InvalidRequestException("Solicitud inválida."));

        mockMvc.perform(get("/api/v1/events").param("page", "0").param("size", "10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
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
