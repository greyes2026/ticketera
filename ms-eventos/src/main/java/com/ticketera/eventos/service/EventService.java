package com.ticketera.eventos.service;

import com.ticketera.eventos.catalog.CatalogInvalidationReason;
import com.ticketera.eventos.catalog.CatalogInvalidationRecorder;
import com.ticketera.eventos.domain.*;
import com.ticketera.eventos.dto.CreateEventRequest;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.exception.*;
import com.ticketera.eventos.persistence.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class EventService {
    
    private final EventRepository eventRepository;
    private final ParticipantRepository participantRepository;
    private final EventParticipantRepository eventParticipantRepository;
    private final EventZoneRepository eventZoneRepository;
    private final EventPublicationRepository eventPublicationRepository;
    private final OutboxRepository outboxRepository;
    private final CatalogInvalidationRecorder catalogInvalidationRecorder;
    private final DateTimeFormatter isoFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
    
    public EventService(EventRepository eventRepository, 
                        ParticipantRepository participantRepository,
                        EventParticipantRepository eventParticipantRepository,
                        EventZoneRepository eventZoneRepository,
                        EventPublicationRepository eventPublicationRepository,
                        OutboxRepository outboxRepository,
                        CatalogInvalidationRecorder catalogInvalidationRecorder) {
        this.eventRepository = eventRepository;
        this.participantRepository = participantRepository;
        this.eventParticipantRepository = eventParticipantRepository;
        this.eventZoneRepository = eventZoneRepository;
        this.eventPublicationRepository = eventPublicationRepository;
        this.outboxRepository = outboxRepository;
        this.catalogInvalidationRecorder = catalogInvalidationRecorder;
    }
    
    @Transactional
    public EventResponse createEvent(CreateEventRequest request, String ownerId) {
        validateCreateEventRequest(request);
        
        String eventId = generateEventId();
        Event event = new Event(eventId, request.getName(), request.getDescription(),
                               request.getType(), request.getCategoryId(),
                               request.getLocation(), parseStartsAt(request.getStartsAt()), ownerId);

        List<EventZone> zones = new ArrayList<>();
        for (CreateEventRequest.ZoneRequest zoneReq : request.getZones()) {
            zones.add(createZoneFromRequest(eventId, zoneReq));
        }

        event = eventRepository.saveAndFlush(event);
        
        // Procesar participantes
        if (request.getParticipants() != null && !request.getParticipants().isEmpty()) {
            for (String participantName : request.getParticipants()) {
                if (participantName == null || participantName.trim().isEmpty()) {
                    throw new InvalidRequestException("Solicitud inválida.");
                }
                Participant participant = getOrCreateParticipant(participantName);
                eventParticipantRepository.save(new EventParticipant(eventId, participant));
            }
        }
        
        // Procesar zonas
        for (EventZone zone : zones) {
            eventZoneRepository.save(zone);
        }
        
        EventResponse response = new EventResponse(event.getEventId(), event.getStatus());
        response.setName(event.getName());
        response.setDescription(event.getDescription());
        response.setType(event.getType());
        response.setCategoryId(event.getCategoryId());
        response.setLocation(event.getLocation());
        response.setStartsAt(event.getStartsAt().toString());
        response.setParticipants(request.getParticipants());
        response.setZones(zones.stream()
                .map(this::mapZoneToResponse)
                .collect(Collectors.toList()));
        return response;
    }
    
    @Transactional
    public EventResponse updateEvent(String eventId, CreateEventRequest request, String ownerId) {
        validateCreateEventRequest(request);
        
        Event event = eventRepository.findByEventIdForUpdate(eventId)
                .orElseThrow(() -> new EventNotFoundException("Evento no encontrado."));
        
        if (!event.getOwnerId().equals(ownerId)) {
            throw new EventNotFoundException("Evento no encontrado.");
        }
        
        if (!event.getStatus().equals("BORRADOR")) {
            throw new com.ticketera.eventos.exception.EventStateConflictException("No se puede editar la oferta del evento en su estado actual.");
        }
        
        // Actualizar datos básicos
        event.setName(request.getName());
        event.setDescription(request.getDescription());
        event.setType(request.getType());
        event.setCategoryId(request.getCategoryId());
        event.setLocation(request.getLocation());
        event.setStartsAt(parseStartsAt(request.getStartsAt()));
        event.setUpdatedAt(OffsetDateTime.now());

        List<EventZone> zones = new ArrayList<>();
        for (CreateEventRequest.ZoneRequest zoneReq : request.getZones()) {
            zones.add(createZoneFromRequest(eventId, zoneReq));
        }

        event = eventRepository.saveAndFlush(event);

        // Limpiar y procesar participantes
        eventParticipantRepository.deleteById_EventId(eventId);
        eventParticipantRepository.flush();
        if (request.getParticipants() != null && !request.getParticipants().isEmpty()) {
            for (String participantName : request.getParticipants()) {
                if (participantName == null || participantName.trim().isEmpty()) {
                    throw new InvalidRequestException("Solicitud inválida.");
                }
                Participant participant = getOrCreateParticipant(participantName);
                eventParticipantRepository.save(new EventParticipant(eventId, participant));
            }
        }
        
        // Limpiar y procesar zonas
        List<EventZone> existingZones = eventZoneRepository.findByEventId(eventId);
        eventZoneRepository.deleteAll(existingZones);
        eventZoneRepository.flush();
        for (EventZone zone : zones) {
            eventZoneRepository.save(zone);
        }
        
        return new EventResponse(event.getEventId(), event.getStatus());
    }

    @Transactional
    public EventResponse updateDescription(String eventId, String description, String userId, List<String> roles) {
        if (description == null || description.isBlank()) {
            throw new InvalidRequestException("Solicitud inválida.");
        }

        Event event = eventRepository.findByEventIdForUpdate(eventId)
                .orElseThrow(() -> new EventNotFoundException("Evento no encontrado."));
        if (!roles.contains("ADMINISTRADOR") && !Objects.equals(event.getOwnerId(), userId)) {
            throw new EventNotFoundException("Evento no encontrado.");
        }
        if (!List.of("BORRADOR", "PUBLICADO", "ERROR_PUBLICACION").contains(event.getStatus())) {
            throw new EventStateConflictException("No se puede actualizar la descripción del evento en su estado actual.");
        }

        String previousDescription = event.getDescription();
        if (eventRepository.updateDescription(eventId, description, OffsetDateTime.now()) != 1) {
            throw new IllegalStateException("No se pudo actualizar la descripción del evento.");
        }
        // Solo un evento PUBLICADO puede estar en el catálogo público. No se filtra por startsAt:
        // un evento ya iniciado todavía puede figurar en un listado cacheado hasta su vencimiento.
        if ("PUBLICADO".equals(event.getStatus()) && !Objects.equals(previousDescription, description)) {
            catalogInvalidationRecorder.record(eventId, CatalogInvalidationReason.DESCRIPTION_UPDATED);
        }
        return new EventResponse(event.getEventId(), event.getStatus());
    }
    
    @Transactional(readOnly = true)
    public EventResponse getEventDetail(String eventId, String userId, List<String> roles) {
        Event event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new EventNotFoundException("Evento no encontrado."));
        
        boolean isAdmin = roles != null && roles.contains("ADMINISTRADOR");
        boolean isOwner = event.getOwnerId().equals(userId);
        OffsetDateTime now = OffsetDateTime.now();
        
        // Validar acceso
        if (!isAdmin && !isOwner) {
            if (!event.getStatus().equals("PUBLICADO") || event.getStartsAt().isBefore(now) 
                    || event.getStartsAt().equals(now)) {
                throw new EventNotFoundException("Evento no encontrado.");
            }
        }

        return detailResponse(event, isOwner || isAdmin);
    }

    /**
     * Arma la respuesta de detalle de un evento ya cargado, sin validar acceso ni abrir una
     * transacción propia. Sin includePrivate omite zonas y configurationVersion, como la vista pública.
     */
    public EventResponse detailResponse(Event event, boolean includePrivate) {
        EventResponse response = new EventResponse();
        response.setEventId(event.getEventId());
        response.setName(event.getName());
        response.setDescription(event.getDescription());
        response.setType(event.getType());
        response.setCategoryId(event.getCategoryId());
        response.setLocation(event.getLocation());
        response.setStartsAt(event.getStartsAt().toString());
        response.setStatus(event.getStatus());
        
        // Agregar participantes
        List<String> participants = eventParticipantRepository.findById_EventId(event.getEventId()).stream()
                .map(ep -> ep.getParticipant().getName())
                .collect(Collectors.toList());
        response.setParticipants(participants);
        
        // Agregar zonas solo para propietario o admin
        if (includePrivate) {
            response.setConfigurationVersion(event.getConfigurationVersion());
            List<EventResponse.ZoneResponse> zones = eventZoneRepository.findByEventId(event.getEventId()).stream()
                    .map(this::mapZoneToResponse)
                    .collect(Collectors.toList());
            response.setZones(zones);
        }
        
        return response;
    }
    
    @Transactional(readOnly = true)
    public Page<EventResponse> listEvents(Integer page, Integer size, String userId, List<String> roles) {
        if (page == null || page < 1 || size == null || size < 1) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        
        boolean isAdmin = roles != null && roles.contains("ADMINISTRADOR");
        boolean isEventOwner = roles != null && roles.contains("EVENT_OWNER");
        boolean isClient = roles != null && roles.contains("CLIENTE");
        
        Pageable pageable = org.springframework.data.domain.PageRequest.of(page - 1, size,
                org.springframework.data.domain.Sort.by("startsAt").ascending());
        
        OffsetDateTime now = OffsetDateTime.now();
        Page<Event> events;
        
        if (isAdmin) {
            // Administrador ve todos los eventos
            events = eventRepository.findAll(pageable);
        } else if (userId != null && isEventOwner) {
            // Event Owner: propios eventos (BORRADOR, ERROR_PUBLICACION, o cualquier estado pasado)
            // + eventos públicos PUBLICADO futuros
            events = eventRepository.findEventOwnerAndPublicEvents(userId, now, pageable);
        } else {
            // Cliente sin EVENT_OWNER o Anónimo: solo públicos futuros
            events = eventRepository.findPublicPublishedEvents(now, pageable);
        }
        
        List<EventResponse> responses = events.getContent().stream()
                .map(event -> {
                    EventResponse resp = new EventResponse();
                    resp.setEventId(event.getEventId());
                    resp.setName(event.getName());
                    resp.setDescription(event.getDescription());
                    resp.setType(event.getType());
                    resp.setCategoryId(event.getCategoryId());
                    resp.setStatus(event.getStatus());
                    resp.setStartsAt(event.getStartsAt().toString());
                    resp.setLocation(event.getLocation());
                    List<String> participants = eventParticipantRepository.findById_EventId(event.getEventId()).stream()
                            .map(ep -> ep.getParticipant().getName())
                            .collect(Collectors.toList());
                    resp.setParticipants(participants);
                    return resp;
                })
                .collect(Collectors.toList());
        
        return new PageImpl<>(responses, pageable, events.getTotalElements());
    }
    
    private Participant getOrCreateParticipant(String name) {
        String normalized = Participant.normalizeName(name);
        return participantRepository.findByNormalizedName(normalized)
                .orElseGet(() -> {
                    Participant p = new Participant(name);
                    return participantRepository.save(p);
                });
    }
    
    private EventZone createZoneFromRequest(String eventId, CreateEventRequest.ZoneRequest zoneReq) {
        if (zoneReq.getZoneId() == null || zoneReq.getZoneId().trim().isEmpty()) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        
        if (zoneReq.getType() == null || (!zoneReq.getType().equals("NUMBERED") && !zoneReq.getType().equals("UNNUMBERED"))) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        
        BigDecimal price;
        try {
            price = PriceNormalizer.normalize(zoneReq.getPriceARS());
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        
        EventZone zone = new EventZone(eventId, zoneReq.getZoneId().trim(), zoneReq.getType(), price);
        
        if (zoneReq.getType().equals("NUMBERED")) {
            if (zoneReq.getCapacity() != null) {
                throw new InvalidRequestException("Solicitud inválida.");
            }
            if (zoneReq.getSeatNumbers() == null || zoneReq.getSeatNumbers().isEmpty()) {
                throw new InvalidRequestException("Solicitud inválida.");
            }
            Set<Integer> seen = new HashSet<>();
            for (Integer seatNumber : zoneReq.getSeatNumbers()) {
                if (seatNumber == null || seatNumber <= 0) {
                    throw new InvalidRequestException("Solicitud inválida.");
                }
                if (!seen.add(seatNumber)) {
                    throw new InvalidRequestException("Solicitud inválida.");
                }
                zone.getSeats().add(new ZoneSeat(zone.getId(), seatNumber));
            }
        } else {
            if (zoneReq.getSeatNumbers() != null) {
                throw new InvalidRequestException("Solicitud inválida.");
            }
            if (zoneReq.getCapacity() == null || zoneReq.getCapacity() <= 0) {
                throw new InvalidRequestException("Solicitud inválida.");
            }
            zone.setCapacity(zoneReq.getCapacity());
        }
        
        return zone;
    }
    
    private EventResponse.ZoneResponse mapZoneToResponse(EventZone zone) {
        EventResponse.ZoneResponse zoneResp = new EventResponse.ZoneResponse();
        zoneResp.setZoneId(zone.getZoneId());
        zoneResp.setPriceARS(zone.getPriceArs().toPlainString());
        zoneResp.setType(zone.getTicketType());
        
        if (zone.getTicketType().equals("NUMBERED")) {
            List<Integer> seatNumbers = zone.getSeats().stream()
                    .map(s -> s.getId().getSeatNumber())
                    .sorted()
                    .collect(Collectors.toList());
            zoneResp.setSeatNumbers(seatNumbers);
        } else {
            zoneResp.setCapacity(zone.getCapacity());
        }
        
        return zoneResp;
    }
    
    private void validateCreateEventRequest(CreateEventRequest request) {
        if (request == null) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        if (request.getName() == null || request.getName().trim().isEmpty()) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        if (request.getDescription() == null || request.getDescription().trim().isEmpty()) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        if (request.getType() == null || request.getType().trim().isEmpty()) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        if (request.getCategoryId() == null || request.getCategoryId().trim().isEmpty()) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        
        List<String> validCategories = Arrays.asList("MUSICA", "DEPORTES", "TEATRO", "CONFERENCIAS", "OTROS");
        if (!validCategories.contains(request.getCategoryId())) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        
        if (request.getParticipants() == null) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        
        if (request.getStartsAt() == null) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        
        if (request.getLocation() == null || request.getLocation().trim().isEmpty()) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        
        if (request.getZones() == null) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
        if (request.getZones().contains(null)) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
    }
    
    private OffsetDateTime parseStartsAt(String startsAt) {
        try {
            OffsetDateTime dt = OffsetDateTime.parse(startsAt, isoFormatter);
            if (!dt.getOffset().getId().equals("-03:00")) {
                throw new InvalidRequestException("Solicitud inválida.");
            }
            return dt;
        } catch (Exception e) {
            throw new InvalidRequestException("Solicitud inválida.");
        }
    }
    
    private String generateEventId() {
        return "evt-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
