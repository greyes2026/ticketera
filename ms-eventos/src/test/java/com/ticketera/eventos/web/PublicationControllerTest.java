package com.ticketera.eventos.web;

import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.config.EventApiSecurityConfiguration;
import com.ticketera.eventos.dto.PublicationStatusResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.service.EventPublicationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PublicationController.class)
@Import(EventApiSecurityConfiguration.class)
class PublicationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventPublicationService publicationService;
    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    void publicationStatusReturnsVersionNullForAnUnpublishedDraft() throws Exception {
        when(jwtTokenProvider.extractUserId("valid-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("valid-token")).thenReturn(List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-1", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-1", null, "BORRADOR", null, null));

        mockMvc.perform(get("/api/v1/events/evt-1/publication-status")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value("evt-1"))
                .andExpect(jsonPath("$.configurationVersion").value(nullValue()))
                .andExpect(jsonPath("$.status").value("BORRADOR"))
                .andExpect(jsonPath("$.reason").value(nullValue()))
                .andExpect(jsonPath("$.message").value(nullValue()));
    }

    @Test
    void unauthorizedEventStatusUsesTheSameNotFoundResponse() throws Exception {
        when(jwtTokenProvider.extractUserId("valid-token")).thenReturn("other-user");
        when(jwtTokenProvider.extractRoles("valid-token")).thenReturn(List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-1", "other-user", List.of("EVENT_OWNER")))
                .thenThrow(new EventNotFoundException("Evento no encontrado."));

        mockMvc.perform(get("/api/v1/events/evt-1/publication-status")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Evento no encontrado."));
    }

    @Test
    void administratorCanReadPublicationStatus() throws Exception {
        when(jwtTokenProvider.extractUserId("admin-token")).thenReturn("admin-1");
        when(jwtTokenProvider.extractRoles("admin-token")).thenReturn(List.of("ADMINISTRADOR"));
        when(publicationService.getStatus("evt-1", "admin-1", List.of("ADMINISTRADOR")))
                .thenReturn(new PublicationStatusResponse("evt-1", 2, "PUBLICADO", null, null));

        mockMvc.perform(get("/api/v1/events/evt-1/publication-status")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configurationVersion").value(2))
                .andExpect(jsonPath("$.status").value("PUBLICADO"));
    }

    @Test
    void missingCredentialsAreRejectedForPublicationStatus() throws Exception {
        mockMvc.perform(get("/api/v1/events/evt-1/publication-status"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        verifyNoInteractions(publicationService);
    }

    @Test
    void malformedTokenIsRejectedAsUnauthorized() throws Exception {
        when(jwtTokenProvider.extractUserId("malformed-token"))
                .thenThrow(new IllegalArgumentException("Invalid JWT"));

        mockMvc.perform(get("/api/v1/events/evt-1/publication-status")
                        .header("Authorization", "Bearer malformed-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        verifyNoInteractions(publicationService);
    }
}
