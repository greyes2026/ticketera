package com.ticketera.eventos.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.dto.CreateEventRequest;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.dto.InitializationCommand;
import com.ticketera.eventos.dto.InitializationResult;
import com.ticketera.eventos.persistence.EventParticipantRepository;
import com.ticketera.eventos.persistence.EventZoneRepository;
import com.ticketera.eventos.persistence.OutboxRepository;
import com.ticketera.eventos.persistence.ZoneSeatRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "TICKETERA_EVENTOS_DB_TESTS", matches = "true")
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=false"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({EventService.class, EventPublicationService.class, ObjectMapper.class})
class EventOfferPersistenceTest {
    @Autowired private EventService eventService;
    @Autowired private EventPublicationService publicationService;
    @Autowired private EventParticipantRepository participants;
    @Autowired private EventZoneRepository zones;
    @Autowired private ZoneSeatRepository seats;
    @Autowired private OutboxRepository outbox;
    @Autowired private EntityManager entityManager;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void createsReplacesAndPublishesPersistedOfferWithoutAffectingOtherEvents() throws Exception {
        String name = "Artista " + UUID.randomUUID();
        CreateEventRequest initial = request(List.of(name, "  " + name.toUpperCase() + "  "), List.of(1, 2), 5);
        String id = eventService.createEvent(initial, "owner").getEventId();
        String otherId = eventService.createEvent(initial, "owner").getEventId();
        clearPersistenceContext();

        assertOffer(id, name, List.of(1, 2), 5);
        assertEquals(1, participants.findByIdEventId(id).size());
        var oldZoneId = zones.findByEventId(id).stream()
                .filter(zone -> zone.getZoneId().equals("PLATEA")).findFirst().orElseThrow().getId();
        assertTrue(eventService.listEvents(1, 1000, "owner", List.of("EVENT_OWNER")).getContent().stream()
                .anyMatch(event -> event.getEventId().equals(id)
                        && event.getParticipants().equals(List.of(name))));

        CreateEventRequest edited = request(List.of(name), List.of(2, 3), 7);
        eventService.updateEvent(id, edited, "owner");
        clearPersistenceContext();
        eventService.updateEvent(id, edited, "owner");
        clearPersistenceContext();

        assertOffer(id, name, List.of(2, 3), 7);
        assertOffer(otherId, name, List.of(1, 2), 5);
        assertEquals(1, participants.findByIdEventId(id).size());
        assertEquals(2, zones.findByEventId(id).size());
        assertFalse(zones.existsById(oldZoneId));
        assertTrue(seats.findByIdZoneId(oldZoneId).isEmpty());
        var numbered = zones.findByEventId(id).stream()
                .filter(zone -> zone.getZoneId().equals("PLATEA")).findFirst().orElseThrow();
        assertEquals(2, seats.findByIdZoneId(numbered.getId()).size());

        publicationService.publish(id, "owner", List.of("EVENT_OWNER"));
        clearPersistenceContext();
        var message = outbox.findAll().stream()
                .filter(item -> item.getEventId().equals(id)
                        && item.getMessageType().equals("inventory.initialize"))
                .findFirst().orElseThrow();
        InitializationCommand command = objectMapper.readValue(message.getMessagePayload(), InitializationCommand.class);
        assertEquals("inventory.initialize", message.getRoutingKey());
        assertEquals(2, command.zones().size());
        var numberedCommand = command.zones().stream()
                .filter(zone -> zone.zoneId().equals("PLATEA")).findFirst().orElseThrow();
        var generalCommand = command.zones().stream()
                .filter(zone -> zone.zoneId().equals("CAMPO")).findFirst().orElseThrow();
        assertEquals(List.of(2, 3), numberedCommand.seatNumbers());
        assertEquals("45000.00", numberedCommand.priceARS());
        assertEquals(7, generalCommand.capacity());
        assertEquals("30000.00", generalCommand.priceARS());

        // Simula un resultado técnico y provoca el primer reintento.
        publicationService.processResult(new InitializationResult(
                command.eventId(),
                command.configurationVersion(),
                command.attemptId(),
                command.correlationId(),
                command.retryNumber(),
                "TECHNICAL_ERROR",
                "PROCESSING_ERROR",
                "Error técnico de prueba"));

        clearPersistenceContext();

        // Recupera el mensaje de inicialización generado para el reintento.
        var retryMessage = outbox.findByEventIdAndCorrelationIdAndMessageTypeOrderByCreatedAtDesc(
                id, command.correlationId(), "inventory.initialize")
                .stream()
                .filter(item -> {
                    try {
                        InitializationCommand payload = objectMapper.readValue(
                                item.getMessagePayload(), InitializationCommand.class);
                        return payload.retryNumber() == 1;
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                })
                .findFirst()
                .orElseThrow();

        InitializationCommand retryCommand = objectMapper.readValue(
                retryMessage.getMessagePayload(), InitializationCommand.class);

        assertEquals(1, retryCommand.retryNumber());
        assertEquals(command.attemptId(), retryCommand.attemptId());
        assertEquals(command.correlationId(), retryCommand.correlationId());

        assertEquals(2, retryCommand.zones().size());

        var retryNumbered = retryCommand.zones().stream()
                .filter(zone -> zone.zoneId().equals("PLATEA"))
                .findFirst().orElseThrow();

        var retryGeneral = retryCommand.zones().stream()
                .filter(zone -> zone.zoneId().equals("CAMPO"))
                .findFirst().orElseThrow();

        assertEquals(List.of(2, 3), retryNumbered.seatNumbers());
        assertEquals("45000.00", retryNumbered.priceARS());
        assertEquals(7, retryGeneral.capacity());
        assertEquals("30000.00", retryGeneral.priceARS());
    }

    private void assertOffer(String id, String participant, List<Integer> seatNumbers, int capacity) {
        EventResponse detail = eventService.getEventDetail(id, "owner", List.of("EVENT_OWNER"));
        assertEquals(List.of(participant), detail.getParticipants());
        assertEquals(2, detail.getZones().size());
        var numbered = detail.getZones().stream()
                .filter(zone -> zone.getZoneId().equals("PLATEA")).findFirst().orElseThrow();
        var general = detail.getZones().stream()
                .filter(zone -> zone.getZoneId().equals("CAMPO")).findFirst().orElseThrow();
        assertEquals(seatNumbers, numbered.getSeatNumbers());
        assertEquals("45000.00", numbered.getPriceARS());
        assertEquals(capacity, general.getCapacity());
        assertEquals("30000.00", general.getPriceARS());
    }

    private void clearPersistenceContext() {
        entityManager.flush();
        entityManager.clear();
    }

    private CreateEventRequest request(List<String> participants, List<Integer> seats, int capacity) {
        CreateEventRequest request = new CreateEventRequest();
        request.setName("Evento de prueba");
        request.setDescription("Prueba de persistencia");
        request.setType("CONCIERTO");
        request.setCategoryId("MUSICA");
        request.setParticipants(participants);
        request.setStartsAt("2026-12-15T21:00:00-03:00");
        request.setLocation("Córdoba");
        CreateEventRequest.ZoneRequest numbered = new CreateEventRequest.ZoneRequest();
        numbered.setZoneId("PLATEA");
        numbered.setPriceARS("45000.00");
        numbered.setType("NUMBERED");
        numbered.setSeatNumbers(seats);
        CreateEventRequest.ZoneRequest general = new CreateEventRequest.ZoneRequest();
        general.setZoneId("CAMPO");
        general.setPriceARS("30000.00");
        general.setType("UNNUMBERED");
        general.setCapacity(capacity);
        request.setZones(new ArrayList<>(List.of(numbered, general)));
        return request;
    }
}
