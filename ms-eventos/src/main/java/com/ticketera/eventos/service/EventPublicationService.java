package com.ticketera.eventos.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.catalog.CatalogInvalidationReason;
import com.ticketera.eventos.catalog.CatalogInvalidationRecorder;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.domain.EventPublication;
import com.ticketera.eventos.domain.EventZone;
import com.ticketera.eventos.domain.Outbox;
import com.ticketera.eventos.dto.InitializationCommand;
import com.ticketera.eventos.dto.InitializationResult;
import com.ticketera.eventos.dto.PublicationAcceptedResponse;
import com.ticketera.eventos.dto.PublicationStatusResponse;
import com.ticketera.eventos.dto.SalesActivationResult;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.exception.InvalidInitializationResultException;
import com.ticketera.eventos.persistence.EventPublicationRepository;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.persistence.EventZoneRepository;
import com.ticketera.eventos.persistence.OutboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class EventPublicationService {

    private static final String INITIALIZATION_MESSAGE_TYPE = "inventory.initialize";
    private static final String EVENT_PUBLISHED_MESSAGE_TYPE = "event.published";
    private static final String DLQ_MESSAGE_TYPE = "publication.dlq";
    private static final String PUBLICATION_UNCONFIRMED = "PUBLICATION_UNCONFIRMED";
    private static final String TIMEOUT_MESSAGE =
            "No se pudo confirmar la publicación. Podés reintentar sin modificar la configuración.";
    private static final int MAX_RETRY_NUMBER = 3;

    private final EventRepository eventRepository;
    private final EventZoneRepository eventZoneRepository;
    private final EventPublicationRepository publicationRepository;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final CatalogInvalidationRecorder catalogInvalidationRecorder;
    private final Duration publicationTimeout;
    private final String initializationRoutingKey;
    private final String eventPublishedRoutingKey;
    private final String deadLetterRoutingKey;

    public EventPublicationService(
            EventRepository eventRepository,
            EventZoneRepository eventZoneRepository,
            EventPublicationRepository publicationRepository,
            OutboxRepository outboxRepository,
            ObjectMapper objectMapper,
            CatalogInvalidationRecorder catalogInvalidationRecorder,
            @Value("${events.publication.timeout:30s}") Duration publicationTimeout,
            @Value("${events.amqp.initialization-routing-key:inventory.initialize}") String initializationRoutingKey,
            @Value("${events.amqp.event-published-routing-key:event.published}") String eventPublishedRoutingKey,
            @Value("${events.amqp.dead-letter-routing-key:events.dlq}") String deadLetterRoutingKey) {
        this.eventRepository = eventRepository;
        this.eventZoneRepository = eventZoneRepository;
        this.publicationRepository = publicationRepository;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.catalogInvalidationRecorder = catalogInvalidationRecorder;
        this.publicationTimeout = publicationTimeout;
        this.initializationRoutingKey = initializationRoutingKey;
        this.eventPublishedRoutingKey = eventPublishedRoutingKey;
        this.deadLetterRoutingKey = deadLetterRoutingKey;
    }

    @Transactional
    public PublicationAcceptedResponse publish(String eventId, String userId, List<String> roles) {
        Event event = findAccessibleEventForUpdate(eventId, userId, roles);

        if ("PENDIENTE_PUBLICACION".equals(event.getStatus())) {
            return new PublicationAcceptedResponse(
                    eventId, event.getConfigurationVersion(), null, event.getStatus());
        }
        if ("PUBLICADO".equals(event.getStatus())) {
            return new PublicationAcceptedResponse(
                    eventId, event.getConfigurationVersion(), null, event.getStatus());
        }
        if (!"BORRADOR".equals(event.getStatus())) {
            throw new EventStateConflictException(
                    "No se puede publicar el evento en su estado actual.");
        }

        int version = event.getConfigurationVersion() == null
                ? 1
                : event.getConfigurationVersion() + 1;
        String attemptId = newId("att-");
        String correlationId = newId("pub-");

        event.setConfigurationVersion(version);
        event.setStatus("PENDIENTE_PUBLICACION");
        event.setUpdatedAt(OffsetDateTime.now());
        eventRepository.save(event);

        EventPublication publication = newPublication(
                eventId, version, attemptId, correlationId, 0);
        publicationRepository.save(publication);
        enqueueInitialization(event, publication);

        return new PublicationAcceptedResponse(
                eventId, version, null, "PENDIENTE_PUBLICACION");
    }

    @Transactional
    public PublicationAcceptedResponse retry(String eventId, String userId, List<String> roles) {
        Event event = findAccessibleEventForUpdate(eventId, userId, roles);
        Integer version = event.getConfigurationVersion();
        if (version == null) {
            throw publicationConflict();
        }

        // Reintento manual de activación: no vuelve a inicializar el inventario.
        if ("PENDING".equals(event.getActivationStatus())
                && "PUBLICATION_UNCONFIRMED".equals(event.getActivationReason())
                && event.getActivationAttemptId() != null) {
            String activationAttemptId = newId("act-");
            event.setActivationAttemptId(activationAttemptId);
            event.setActivationRetryNumber(0);
            event.setActivationReason(null);
            event.setActivationMessage(null);
            event.setStatus("PENDIENTE_PUBLICACION");
            event.setUpdatedAt(OffsetDateTime.now());
            eventRepository.save(event);
            enqueueEventPublished(event);
            return new PublicationAcceptedResponse(
                    eventId, version, activationAttemptId, "PENDIENTE_PUBLICACION");
        }

        List<EventPublication> records = publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(eventId, version);
        if (records.isEmpty()) {
            throw publicationConflict();
        }

        EventPublication latest = records.get(0);
        if ("PENDIENTE_PUBLICACION".equals(event.getStatus())
                && hasManualAttempt(records)
                && EventPublication.PENDING.equals(latest.getStatus())) {
            return new PublicationAcceptedResponse(
                    eventId, version, latest.getAttemptId(), "PENDIENTE_PUBLICACION");
        }

        if (!"ERROR_PUBLICACION".equals(event.getStatus())
                || !isRetryableExhaustion(latest)) {
            throw publicationConflict();
        }

        String attemptId = newId("att-");
        EventPublication publication = newPublication(
                eventId, version, attemptId, latest.getCorrelationId(), 0);
        publicationRepository.save(publication);
        event.setStatus("PENDIENTE_PUBLICACION");
        event.setUpdatedAt(OffsetDateTime.now());
        eventRepository.save(event);
        enqueueInitialization(event, publication);

        return new PublicationAcceptedResponse(
                eventId, version, attemptId, "PENDIENTE_PUBLICACION");
    }

    @Transactional(readOnly = true)
    public PublicationStatusResponse getStatus(String eventId, String userId, List<String> roles) {
        Event event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> eventNotFound());
        if (!isAdministrator(roles) && !Objects.equals(event.getOwnerId(), userId)) {
            throw eventNotFound();
        }

        String reason = null;
        String message = null;
        if ("ERROR_PUBLICACION".equals(event.getStatus())
                && event.getConfigurationVersion() != null) {
            List<EventPublication> records = publicationRepository
                    .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(
                            eventId, event.getConfigurationVersion());
            if (!records.isEmpty()) {
                reason = records.get(0).getReason();
                message = records.get(0).getMessage();
            }
        }

        return new PublicationStatusResponse(
                eventId, event.getConfigurationVersion(), event.getStatus(), reason, message);
    }

    @Transactional
    public void processResult(InitializationResult result) {
        validateResult(result);
        Event event = eventRepository.findByEventIdForUpdate(result.eventId())
                .orElse(null);
        if (event == null || !Objects.equals(event.getConfigurationVersion(), result.configurationVersion())) {
            return;
        }

        EventPublication publication = publicationRepository
                .findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber(
                        result.eventId(), result.configurationVersion(), result.attemptId(), result.retryNumber())
                .orElse(null);
        if (publication == null
                || !Objects.equals(publication.getCorrelationId(), result.correlationId())
                || !isCurrentAttempt(result.eventId(), result.configurationVersion(), result.attemptId())) {
            return;
        }

        if ("SUCCESS".equals(result.status())) {
            processSuccess(event, publication);
            return;
        }
        if (!EventPublication.PENDING.equals(publication.getStatus())
                || !"PENDIENTE_PUBLICACION".equals(event.getStatus())) {
            return;
        }

        publication.setStatus(result.status());
        publication.setReason(result.reason());
        publication.setMessage(result.message());
        publication.setUpdatedAt(OffsetDateTime.now());
        publicationRepository.save(publication);

        if ("REJECTED".equals(result.status())) {
            event.setStatus("ERROR_PUBLICACION");
            event.setUpdatedAt(OffsetDateTime.now());
            eventRepository.save(event);
            return;
        }

        if (publication.getRetryNumber() < MAX_RETRY_NUMBER) {
            queueNextRetry(event, publication);
        } else {
            finishExhaustedPublication(event, publication);
        }
    }

    @Transactional
    public int processExpiredPublications() {
        OffsetDateTime cutoff = OffsetDateTime.now().minus(publicationTimeout);
        List<Outbox> expiredCommands = outboxRepository
                .findByMessageTypeAndPublishedTrueAndPublishedAtBeforeOrderByPublishedAtAsc(
                        INITIALIZATION_MESSAGE_TYPE, cutoff);
        int processed = 0;

        for (Outbox outbox : expiredCommands) {
            InitializationCommand command = readCommand(outbox.getMessagePayload());
            Event event = eventRepository.findByEventIdForUpdate(command.eventId())
                    .orElse(null);
            if (event == null
                    || !Objects.equals(event.getConfigurationVersion(), command.configurationVersion())
                    || !"PENDIENTE_PUBLICACION".equals(event.getStatus())
                    || !isCurrentAttempt(command.eventId(), command.configurationVersion(), command.attemptId())) {
                continue;
            }

            EventPublication publication = publicationRepository
                    .findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber(
                            command.eventId(), command.configurationVersion(),
                            command.attemptId(), command.retryNumber())
                    .orElse(null);
            if (publication == null
                    || !Objects.equals(publication.getCorrelationId(), command.correlationId())
                    || !EventPublication.PENDING.equals(publication.getStatus())) {
                continue;
            }

            publication.setStatus(EventPublication.TIMEOUT);
            publication.setReason(PUBLICATION_UNCONFIRMED);
            publication.setMessage(TIMEOUT_MESSAGE);
            publication.setUpdatedAt(OffsetDateTime.now());
            publicationRepository.save(publication);

            if (publication.getRetryNumber() < MAX_RETRY_NUMBER) {
                queueNextRetry(event, publication);
            } else {
                finishExhaustedPublication(event, publication);
            }
            processed++;
        }

        processed += processExpiredActivations(cutoff);
        return processed;
    }

    private int processExpiredActivations(OffsetDateTime cutoff) {
        List<Outbox> expiredMessages = outboxRepository
                .findByMessageTypeAndPublishedTrueAndPublishedAtBeforeOrderByPublishedAtAsc(
                        EVENT_PUBLISHED_MESSAGE_TYPE, cutoff);
        int processed = 0;

        for (Outbox outbox : expiredMessages) {
            PublishedEvent message = readPublishedEvent(outbox.getMessagePayload());
            Event event = eventRepository.findByEventIdForUpdate(message.eventId()).orElse(null);
            if (event == null
                    || !Objects.equals(event.getConfigurationVersion(), message.configurationVersion())
                    || !Objects.equals(event.getActivationAttemptId(), message.activationAttemptId())
                    || !Objects.equals(event.getActivationRetryNumber(), message.activationRetryNumber())
                    || !"PENDING".equals(event.getActivationStatus())
                    || "ERROR_PUBLICACION".equals(event.getStatus())
                    || !Objects.equals(currentCorrelationId(event), outbox.getCorrelationId())) {
                continue;
            }

            if (event.getActivationRetryNumber() < MAX_RETRY_NUMBER) {
                event.setActivationRetryNumber(event.getActivationRetryNumber() + 1);
                event.setUpdatedAt(OffsetDateTime.now());
                eventRepository.save(event);
                enqueueEventPublished(event);
            } else {
                event.setStatus("ERROR_PUBLICACION");
                event.setActivationReason(PUBLICATION_UNCONFIRMED);
                event.setActivationMessage(
                        "No se recibió confirmación de Ventas sobre la activación. Podés reintentar sin reinicializar el inventario.");
                event.setUpdatedAt(OffsetDateTime.now());
                eventRepository.save(event);
            }
            processed++;
        }
        return processed;
    }

    private PublishedEvent readPublishedEvent(String payload) {
        try {
            return objectMapper.readValue(payload, PublishedEvent.class);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo leer un mensaje event.published persistido.", e);
        }
    }

    private void processSuccess(Event event, EventPublication publication) {
        if (!EventPublication.PENDING.equals(publication.getStatus())
                && !EventPublication.TECHNICAL_ERROR.equals(publication.getStatus())
                && !EventPublication.TIMEOUT.equals(publication.getStatus())) {
            return;
        }

        List<EventPublication> records = publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(
                        event.getEventId(), event.getConfigurationVersion());
        EventPublication latest = records.isEmpty() ? null : records.get(0);
        if ("ERROR_PUBLICACION".equals(event.getStatus())
                && latest != null
                && EventPublication.REJECTED.equals(latest.getStatus())) {
            return;
        }
        if (!"PENDIENTE_PUBLICACION".equals(event.getStatus())
                && !"ERROR_PUBLICACION".equals(event.getStatus())) {
            return;
        }

        publication.setStatus(EventPublication.SUCCESS);
        publication.setReason(null);
        publication.setMessage(null);
        publication.setUpdatedAt(OffsetDateTime.now());
        publicationRepository.save(publication);

        // SUCCESS de inicialización no equivale a ventas activadas.
        if (event.getActivationAttemptId() == null
                || !"PENDING".equals(event.getActivationStatus())) {
            event.setActivationAttemptId(newId("act-"));
            event.setActivationRetryNumber(0);
            event.setActivationStatus("PENDING");
            event.setActivationReason(null);
            event.setActivationMessage(null);
        }
        event.setStatus("PENDIENTE_PUBLICACION");
        event.setUpdatedAt(OffsetDateTime.now());
        eventRepository.save(event);
        enqueueEventPublished(event);
    }

    @Transactional
    public void processActivationResult(SalesActivationResult result) {
        validateActivationResult(result);

        Event event = eventRepository.findByEventIdForUpdate(result.eventId()).orElse(null);
        if (event == null
                || !Objects.equals(event.getConfigurationVersion(), result.configurationVersion())
                || !Objects.equals(event.getActivationAttemptId(), result.activationAttemptId())
                || !Objects.equals(event.getActivationRetryNumber(), result.activationRetryNumber())
                || !"PENDING".equals(event.getActivationStatus())
                || !Objects.equals(currentCorrelationId(event), result.correlationId())) {
            return;
        }

        boolean published = "SUCCESS".equals(result.status());
        if (published) {
            event.setActivationStatus("SUCCESS");
            event.setActivationReason(null);
            event.setActivationMessage(null);
            event.setStatus("PUBLICADO");
        } else {
            event.setActivationStatus("REJECTED");
            event.setActivationReason(result.reason());
            event.setActivationMessage(result.message());
            event.setStatus("ERROR_PUBLICACION");
        }
        event.setUpdatedAt(OffsetDateTime.now());
        eventRepository.save(event);

        // Única entrada al catálogo público. Las guardas anteriores descartan reentregas,
        // por lo que la invalidación se registra una sola vez por transición.
        if (published) {
            catalogInvalidationRecorder.record(event.getEventId(), CatalogInvalidationReason.EVENT_PUBLISHED);
        }
    }

    private void validateActivationResult(SalesActivationResult result) {
        if (result == null
                || isBlank(result.eventId())
                || result.configurationVersion() == null
                || isBlank(result.activationAttemptId())
                || isBlank(result.correlationId())
                || result.activationRetryNumber() == null
                || result.activationRetryNumber() < 0
                || result.activationRetryNumber() > MAX_RETRY_NUMBER
                || result.status() == null) {
            throw new InvalidInitializationResultException("Resultado de activación inválido.");
        }
        if ("SUCCESS".equals(result.status())) {
            if (result.reason() != null || result.message() != null) {
                throw new InvalidInitializationResultException("Resultado SUCCESS de activación inválido.");
            }
        } else if ("REJECTED".equals(result.status())) {
            if (isBlank(result.reason())) {
                throw new InvalidInitializationResultException("El rechazo de activación requiere reason.");
            }
        } else {
            throw new InvalidInitializationResultException("Estado de resultado de activación desconocido.");
        }
    }

    private void enqueueEventPublished(Event event) {
        String correlationId = currentCorrelationId(event);

        PublishedEvent message = new PublishedEvent(
                event.getEventId(),
                event.getConfigurationVersion(),
                event.getActivationAttemptId(),
                correlationId,
                event.getActivationRetryNumber());

        saveOutbox(
                event.getEventId(),
                correlationId,
                EVENT_PUBLISHED_MESSAGE_TYPE,
                eventPublishedRoutingKey,
                toJson(message));
    }

    private String currentCorrelationId(Event event) {
        List<EventPublication> records = publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(
                        event.getEventId(), event.getConfigurationVersion());
        if (records.isEmpty()) {
            throw new IllegalStateException("No se encontró la publicación que originó la activación.");
        }
        return records.get(0).getCorrelationId();
    }

    private void queueNextRetry(Event event, EventPublication previous) {
        EventPublication next = newPublication(
                previous.getEventId(),
                previous.getConfigurationVersion(),
                previous.getAttemptId(),
                previous.getCorrelationId(),
                previous.getRetryNumber() + 1);
        publicationRepository.save(next);
        enqueueInitialization(event, next);
    }

    private void finishExhaustedPublication(Event event, EventPublication publication) {
        event.setStatus("ERROR_PUBLICACION");
        event.setUpdatedAt(OffsetDateTime.now());
        eventRepository.save(event);
        Outbox commandOutbox = findInitializationOutbox(publication);
        saveOutbox(
                publication.getEventId(),
                publication.getCorrelationId(),
                DLQ_MESSAGE_TYPE,
                deadLetterRoutingKey,
                commandOutbox.getMessagePayload());
    }

    private void enqueueInitialization(Event event, EventPublication publication) {
        InitializationCommand command = commandFor(event, publication);
        saveOutbox(
                event.getEventId(),
                publication.getCorrelationId(),
                INITIALIZATION_MESSAGE_TYPE,
                initializationRoutingKey,
                toJson(command));
    }

    private InitializationCommand commandFor(Event event, EventPublication publication) {
        List<InitializationCommand.ZoneData> zones = new ArrayList<>();
        for (EventZone zone : eventZoneRepository.findByEventId(event.getEventId())) {
            if ("NUMBERED".equals(zone.getTicketType())) {
                List<Integer> seats = zone.getSeats().stream()
                        .map(seat -> seat.getId().getSeatNumber())
                        .sorted()
                        .toList();
                zones.add(new InitializationCommand.ZoneData(
                        zone.getZoneId(),
                        zone.getPriceArs().toPlainString(),
                        zone.getTicketType(),
                        seats,
                        null));
            } else {
                zones.add(new InitializationCommand.ZoneData(
                        zone.getZoneId(),
                        zone.getPriceArs().toPlainString(),
                        zone.getTicketType(),
                        null,
                        zone.getCapacity()));
            }
        }
        return new InitializationCommand(
                event.getEventId(),
                publication.getConfigurationVersion(),
                publication.getAttemptId(),
                publication.getCorrelationId(),
                publication.getRetryNumber(),
                new InitializationCommand.EventData(
                        event.getName(), event.getStartsAt().toString(), event.getLocation()),
                zones);
    }

    private EventPublication newPublication(
            String eventId, Integer version, String attemptId, String correlationId, int retryNumber) {
        EventPublication publication = new EventPublication(
                eventId, version, attemptId, correlationId, retryNumber, EventPublication.PENDING);
        List<EventPublication> previous = publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(eventId, version);
        OffsetDateTime createdAt = OffsetDateTime.now();
        if (!previous.isEmpty() && !createdAt.isAfter(previous.get(0).getCreatedAt())) {
            createdAt = previous.get(0).getCreatedAt().plusNanos(1_000);
        }
        publication.setCreatedAt(createdAt);
        publication.setUpdatedAt(createdAt);
        return publication;
    }

    private Outbox findInitializationOutbox(EventPublication publication) {
        List<Outbox> commands = outboxRepository
                .findByEventIdAndCorrelationIdAndMessageTypeOrderByCreatedAtDesc(
                        publication.getEventId(), publication.getCorrelationId(), INITIALIZATION_MESSAGE_TYPE);
        for (Outbox command : commands) {
            InitializationCommand payload = readCommand(command.getMessagePayload());
            if (Objects.equals(payload.configurationVersion(), publication.getConfigurationVersion())
                    && Objects.equals(payload.attemptId(), publication.getAttemptId())
                    && Objects.equals(payload.retryNumber(), publication.getRetryNumber())) {
                return command;
            }
        }
        throw new IllegalStateException("No se encontró el comando de inicialización agotado en la outbox.");
    }

    private void saveOutbox(
            String eventId, String correlationId, String messageType, String routingKey, String payload) {
        outboxRepository.save(new Outbox(eventId, correlationId, messageType, routingKey, payload));
    }

    private InitializationCommand readCommand(String payload) {
        try {
            return objectMapper.readValue(payload, InitializationCommand.class);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo leer un comando de publicación persistido.", e);
        }
    }

    private String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo serializar un mensaje de publicación.", e);
        }
    }

    private boolean isCurrentAttempt(String eventId, Integer version, String attemptId) {
        List<EventPublication> records = publicationRepository
                .findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(eventId, version);
        return !records.isEmpty() && Objects.equals(records.get(0).getAttemptId(), attemptId);
    }

    private boolean hasManualAttempt(List<EventPublication> records) {
        String firstAttempt = records.get(0).getAttemptId();
        return records.stream().anyMatch(record -> !Objects.equals(record.getAttemptId(), firstAttempt));
    }

    private boolean isRetryableExhaustion(EventPublication publication) {
        return publication.getRetryNumber() == MAX_RETRY_NUMBER
                && (EventPublication.TECHNICAL_ERROR.equals(publication.getStatus())
                || EventPublication.TIMEOUT.equals(publication.getStatus()));
    }

    private void validateResult(InitializationResult result) {
        if (result == null
                || isBlank(result.eventId())
                || result.configurationVersion() == null
                || isBlank(result.attemptId())
                || isBlank(result.correlationId())
                || result.retryNumber() == null
                || result.retryNumber() < 0
                || result.retryNumber() > MAX_RETRY_NUMBER
                || result.status() == null) {
            throw new InvalidInitializationResultException("Resultado de inicialización inválido.");
        }
        if ("SUCCESS".equals(result.status())) {
            if (result.reason() != null || result.message() != null) {
                throw new InvalidInitializationResultException("Resultado SUCCESS inválido.");
            }
        } else if ("REJECTED".equals(result.status()) || "TECHNICAL_ERROR".equals(result.status())) {
            if (isBlank(result.reason())) {
                throw new InvalidInitializationResultException("El resultado requiere reason.");
            }
            if ("TECHNICAL_ERROR".equals(result.status())
                    && !"PROCESSING_ERROR".equals(result.reason())) {
                throw new InvalidInitializationResultException(
                        "TECHNICAL_ERROR requiere reason PROCESSING_ERROR.");
            }
        } else {
            throw new InvalidInitializationResultException(
                    "Estado de resultado de inicialización desconocido.");
        }
    }

    private Event findAccessibleEventForUpdate(String eventId, String userId, List<String> roles) {
        Event event = eventRepository.findByEventIdForUpdate(eventId)
                .orElseThrow(() -> eventNotFound());
        if (!isAdministrator(roles) && !Objects.equals(event.getOwnerId(), userId)) {
            throw eventNotFound();
        }
        return event;
    }

    private boolean isAdministrator(List<String> roles) {
        return roles != null && roles.contains("ADMINISTRADOR");
    }

    private EventNotFoundException eventNotFound() {
        return new EventNotFoundException("Evento no encontrado.");
    }

    private EventStateConflictException publicationConflict() {
        return new EventStateConflictException(
                "No se puede reintentar la publicación del evento en su estado actual.");
    }

    private String newId(String prefix) {
        return prefix + UUID.randomUUID();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record PublishedEvent(
            String eventId,
            Integer configurationVersion,
            String activationAttemptId,
            String correlationId,
            Integer activationRetryNumber) {
    }
}
