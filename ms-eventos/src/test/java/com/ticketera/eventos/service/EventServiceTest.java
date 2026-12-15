package com.ticketera.eventos.service;

import com.ticketera.eventos.catalog.CatalogInvalidationRecorder;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.domain.EventZone;
import com.ticketera.eventos.dto.CreateEventRequest;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.persistence.EventParticipantRepository;
import com.ticketera.eventos.persistence.EventPublicationRepository;
import com.ticketera.eventos.persistence.EventZoneRepository;
import com.ticketera.eventos.persistence.OutboxRepository;
import com.ticketera.eventos.persistence.ParticipantRepository;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class EventServiceTest {

    @Test
    void createEventReturnsCompleteResponseWithNumberedAndUnnumberedZones() {
        EventRepository eventRepository = mock(EventRepository.class);
        ParticipantRepository participantRepository = mock(ParticipantRepository.class);
        EventParticipantRepository eventParticipantRepository = mock(EventParticipantRepository.class);
        EventZoneRepository eventZoneRepository = mock(EventZoneRepository.class);
        EventPublicationRepository eventPublicationRepository = mock(EventPublicationRepository.class);
        OutboxRepository outboxRepository = mock(OutboxRepository.class);
        CatalogInvalidationRecorder catalogInvalidationRecorder = mock(CatalogInvalidationRecorder.class);

        when(eventRepository.saveAndFlush(any(Event.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        EventService eventService = new EventService(
                eventRepository,
                participantRepository,
                eventParticipantRepository,
                eventZoneRepository,
                eventPublicationRepository,
                outboxRepository,
                catalogInvalidationRecorder
        );

        CreateEventRequest request = new CreateEventRequest();
        request.setName("Evento de prueba");
        request.setDescription("Descripción del evento");
        request.setType("CONCIERTO");
        request.setCategoryId("MUSICA");
        request.setLocation("Salta");
        request.setStartsAt("2027-01-15T20:30:00-03:00");
        request.setParticipants(List.of());

        CreateEventRequest.ZoneRequest numberedZone = new CreateEventRequest.ZoneRequest();
        numberedZone.setZoneId("PLATEA");
        numberedZone.setType("NUMBERED");
        numberedZone.setPriceARS("1250.50");
        numberedZone.setSeatNumbers(List.of(12, 10));

        CreateEventRequest.ZoneRequest unnumberedZone = new CreateEventRequest.ZoneRequest();
        unnumberedZone.setZoneId("GENERAL");
        unnumberedZone.setType("UNNUMBERED");
        unnumberedZone.setPriceARS("800");
        unnumberedZone.setCapacity(300);

        request.setZones(Arrays.asList(numberedZone, unnumberedZone));
	
        EventResponse response = eventService.createEvent(request, "owner-1");

        assertNotNull(response);
        assertTrue(response.getEventId().startsWith("evt-"));
        assertEquals("BORRADOR", response.getStatus());
        assertEquals("Evento de prueba", response.getName());
        assertEquals("Descripción del evento", response.getDescription());
        assertEquals("CONCIERTO", response.getType());
        assertEquals("MUSICA", response.getCategoryId());
        assertEquals("Salta", response.getLocation());
        assertEquals("2027-01-15T20:30-03:00", response.getStartsAt());
        assertEquals(List.of(), response.getParticipants());

        assertNotNull(response.getZones());
        assertEquals(2, response.getZones().size());

        EventResponse.ZoneResponse numberedResponse = response.getZones().get(0);
        assertEquals("PLATEA", numberedResponse.getZoneId());
        assertEquals("NUMBERED", numberedResponse.getType());
        assertEquals("1250.50", numberedResponse.getPriceARS());
        assertEquals(List.of(10, 12), numberedResponse.getSeatNumbers());
        assertNull(numberedResponse.getCapacity());

        EventResponse.ZoneResponse unnumberedResponse = response.getZones().get(1);
        assertEquals("GENERAL", unnumberedResponse.getZoneId());
        assertEquals("UNNUMBERED", unnumberedResponse.getType());
        assertEquals("800.00", unnumberedResponse.getPriceARS());
        assertEquals(300, unnumberedResponse.getCapacity());
        assertNull(unnumberedResponse.getSeatNumbers());

        verify(eventRepository).saveAndFlush(any(Event.class));
        verify(eventZoneRepository, times(2)).save(any(EventZone.class));
    }
}
