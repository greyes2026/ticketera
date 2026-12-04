package com.ticketera.eventos.web;

import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.config.EventApiSecurityConfiguration;
import com.ticketera.eventos.dto.PublicationStatusResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.exception.SalesCloseException;
import com.ticketera.eventos.dto.SalesCloseResponse;
import com.ticketera.eventos.service.EventPublicationService;
import com.ticketera.eventos.service.UnpublicationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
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
    @MockitoBean
    private UnpublicationService unpublicationService;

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

    @Test
    void unpublishBorradoReturnsOk() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-1", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-1", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-1", null, "BORRADOR", null, null));

        mockMvc.perform(post("/api/v1/events/evt-1/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value("evt-1"))
                .andExpect(jsonPath("$.status").value("BORRADOR"))
                .andExpect(jsonPath("$.length()").value(2));

        verify(unpublicationService, times(1)).prepareUnpublication("evt-1", "owner-1", List.of("EVENT_OWNER"));
        verify(publicationService, times(1)).getStatus("evt-1", "owner-1", List.of("EVENT_OWNER"));
    }

    @Test
    void unpublishErrorPublicacionReturnsOk() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-2", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-2", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-2", 2, "ERROR_PUBLICACION", null, null));
        doNothing().when(unpublicationService).unpublishFromError("evt-2", "owner-1", List.of("EVENT_OWNER"));

        mockMvc.perform(post("/api/v1/events/evt-2/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value("evt-2"))
                .andExpect(jsonPath("$.configurationVersion").value(2))
                .andExpect(jsonPath("$.status").value("BORRADOR"))
                .andExpect(jsonPath("$.length()").value(3));

        verify(unpublicationService, times(1)).unpublishFromError("evt-2", "owner-1", List.of("EVENT_OWNER"));
        verify(publicationService, times(1)).getStatus("evt-2", "owner-1", List.of("EVENT_OWNER"));
    }

    @Test
    void unpublishErrorPublicacionWithoutConfigurationVersionReturnsConflict() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-11", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-11", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-11", null, "ERROR_PUBLICACION", null, null));

        mockMvc.perform(post("/api/v1/events/evt-11/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_STATE_CONFLICT"));

        verify(publicationService, times(1)).getStatus("evt-11", "owner-1", List.of("EVENT_OWNER"));
        verify(unpublicationService, never())
                .unpublishFromError("evt-11", "owner-1", List.of("EVENT_OWNER"));
    }

    @Test
    void unpublishPublicadoReturnsOkWithSalesClose() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-3", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-3", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-3", 1, "PUBLICADO", null, null));
        SalesCloseResponse salesResponse = new SalesCloseResponse("CLOSED", "evt-3", 1);
        when(unpublicationService.callSalesClose("evt-3", 1, "Bearer owner-token"))
                .thenReturn(salesResponse);
        doNothing().when(unpublicationService).persistUnpublication("evt-3", "owner-1", List.of("EVENT_OWNER"), "PUBLICADO", 1);

        mockMvc.perform(post("/api/v1/events/evt-3/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value("evt-3"))
                .andExpect(jsonPath("$.configurationVersion").value(1))
                .andExpect(jsonPath("$.status").value("BORRADOR"))
                .andExpect(jsonPath("$.length()").value(3));

        verify(unpublicationService, times(1)).callSalesClose("evt-3", 1, "Bearer owner-token");
        verify(unpublicationService, times(1)).persistUnpublication("evt-3", "owner-1", List.of("EVENT_OWNER"), "PUBLICADO", 1);
        verify(publicationService, times(1)).getStatus("evt-3", "owner-1", List.of("EVENT_OWNER"));
    }

    @Test
    void unpublishPublicadoWithoutConfigurationVersionReturnsConflict() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-12", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-12", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-12", null, "PUBLICADO", null, null));

        mockMvc.perform(post("/api/v1/events/evt-12/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_STATE_CONFLICT"));

        verify(publicationService, times(1)).getStatus("evt-12", "owner-1", List.of("EVENT_OWNER"));
        verify(unpublicationService, never()).callSalesClose("evt-12", null, "Bearer owner-token");
        verify(unpublicationService, never()).persistUnpublication(any(), any(), any(), any(), any());
    }

    @Test
    void unpublishPersistenceFailureReturnsGenericInternalError() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-10", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-10", 1, "PUBLICADO", null, null));
        when(unpublicationService.callSalesClose("evt-10", 1, "Bearer owner-token"))
                .thenReturn(new SalesCloseResponse("CLOSED", "evt-10", 1));
        doThrow(new RuntimeException("DB error"))
                .when(unpublicationService)
                .persistUnpublication("evt-10", "owner-1", List.of("EVENT_OWNER"), "PUBLICADO", 1);

        mockMvc.perform(post("/api/v1/events/evt-10/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("Error interno."))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void unpublishPendientePublicacionReturnsConflict() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doThrow(new EventStateConflictException("PENDIENTE_PUBLICACION")).when(unpublicationService)
                .prepareUnpublication("evt-4", "owner-1", List.of("EVENT_OWNER"));

        mockMvc.perform(post("/api/v1/events/evt-4/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_STATE_CONFLICT"));
    }

    @Test
    void unpublishEventNotFoundReturnsNotFound() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doThrow(new EventNotFoundException("No existe")).when(unpublicationService)
                .prepareUnpublication("evt-999", "owner-1", List.of("EVENT_OWNER"));

        mockMvc.perform(post("/api/v1/events/evt-999/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @Test
    void unpublishSalesCloseErrorReturnsServiceUnavailable() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-5", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-5", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-5", 1, "PUBLICADO", null, null));
        when(unpublicationService.callSalesClose("evt-5", 1, "Bearer owner-token"))
                .thenThrow(new SalesCloseException("SALES_CLOSE_UNCONFIRMED", "Network error"));

        mockMvc.perform(post("/api/v1/events/evt-5/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SALES_CLOSE_UNCONFIRMED"));
    }

    @Test
    void unpublishMissingAuthorizationReturnsUnauthorized() throws Exception {
        mockMvc.perform(post("/api/v1/events/evt-1/unpublication"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        verifyNoInteractions(unpublicationService);
    }

    @Test
    void unpublishWithNullEventIdInSalesResponseReturnsServiceUnavailable() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-6", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-6", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-6", 1, "PUBLICADO", null, null));
        
        // SalesCloseResponse con eventId == null
        SalesCloseResponse invalidResponse = new SalesCloseResponse("CLOSED", null, 1);
        when(unpublicationService.callSalesClose("evt-6", 1, "Bearer owner-token"))
                .thenReturn(invalidResponse);

        mockMvc.perform(post("/api/v1/events/evt-6/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SALES_CLOSE_UNCONFIRMED"));

        // Verificar que persistUnpublication NO fue llamado
        verify(unpublicationService, never()).persistUnpublication(any(), any(), any(), any(), any());
    }

    @Test
    void unpublishWithNullConfigurationVersionInSalesResponseReturnsServiceUnavailable() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-7", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-7", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-7", 1, "PUBLICADO", null, null));
        
        // SalesCloseResponse con configurationVersion == null
        SalesCloseResponse invalidResponse = new SalesCloseResponse("CLOSED", "evt-7", null);
        when(unpublicationService.callSalesClose("evt-7", 1, "Bearer owner-token"))
                .thenReturn(invalidResponse);

        mockMvc.perform(post("/api/v1/events/evt-7/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SALES_CLOSE_UNCONFIRMED"));

        // Verificar que persistUnpublication NO fue llamado
        verify(unpublicationService, never()).persistUnpublication(any(), any(), any(), any(), any());
    }

    @Test
    void unpublishWithConcurrentStateChangeReturnsConflict() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-8", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-8", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-8", 1, "PUBLICADO", null, null));
        
        SalesCloseResponse validResponse = new SalesCloseResponse("CLOSED", "evt-8", 1);
        when(unpublicationService.callSalesClose("evt-8", 1, "Bearer owner-token"))
                .thenReturn(validResponse);
        
        // persistUnpublication lanza SalesCloseException con EVENT_STATE_CONFLICT
        doThrow(new SalesCloseException("EVENT_STATE_CONFLICT", "El evento cambió de estado concurrentemente"))
                .when(unpublicationService).persistUnpublication("evt-8", "owner-1", List.of("EVENT_OWNER"), "PUBLICADO", 1);

        mockMvc.perform(post("/api/v1/events/evt-8/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_STATE_CONFLICT"));
    }

    @Test
    void unpublishWithConcurrentConfigurationVersionChangeReturnsConflict() throws Exception {
        when(jwtTokenProvider.extractUserId("owner-token")).thenReturn("owner-1");
        when(jwtTokenProvider.extractRoles("owner-token")).thenReturn(List.of("EVENT_OWNER"));
        doNothing().when(unpublicationService).prepareUnpublication("evt-9", "owner-1", List.of("EVENT_OWNER"));
        when(publicationService.getStatus("evt-9", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new PublicationStatusResponse("evt-9", 1, "PUBLICADO", null, null));
        
        SalesCloseResponse validResponse = new SalesCloseResponse("CLOSED", "evt-9", 1);
        when(unpublicationService.callSalesClose("evt-9", 1, "Bearer owner-token"))
                .thenReturn(validResponse);
        
        // persistUnpublication lanza SalesCloseException con EVENT_CONFIGURATION_CONFLICT
        doThrow(new SalesCloseException("EVENT_CONFIGURATION_CONFLICT", "La versión de configuración cambió concurrentemente"))
                .when(unpublicationService).persistUnpublication("evt-9", "owner-1", List.of("EVENT_OWNER"), "PUBLICADO", 1);

        mockMvc.perform(post("/api/v1/events/evt-9/unpublication")
                        .header("Authorization", "Bearer owner-token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_CONFIGURATION_CONFLICT"));
    }
}
