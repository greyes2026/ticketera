package com.ticketera.eventos.web;

import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.config.EventApiSecurityConfiguration;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.service.EventService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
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
}
