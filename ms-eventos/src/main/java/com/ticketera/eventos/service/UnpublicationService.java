package com.ticketera.eventos.service;

import com.ticketera.eventos.catalog.CatalogInvalidationReason;
import com.ticketera.eventos.catalog.CatalogInvalidationRecorder;
import com.ticketera.eventos.client.SalesCloseClient;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.dto.SalesCloseResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.exception.SalesCloseException;
import com.ticketera.eventos.persistence.EventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Objects;

@Service
public class UnpublicationService {

    private static final Logger logger = LoggerFactory.getLogger(UnpublicationService.class);

    private final EventRepository eventRepository;
    private final SalesCloseClient salesCloseClient;
    private final CatalogInvalidationRecorder catalogInvalidationRecorder;

    public UnpublicationService(
            EventRepository eventRepository,
            SalesCloseClient salesCloseClient,
            CatalogInvalidationRecorder catalogInvalidationRecorder) {
        this.eventRepository = eventRepository;
        this.salesCloseClient = salesCloseClient;
        this.catalogInvalidationRecorder = catalogInvalidationRecorder;
    }

    @Transactional(readOnly = true)
    public void prepareUnpublication(String eventId, String userId, java.util.List<String> roles) {
        Event event = findAccessibleEvent(eventId, userId, roles);

        String status = event.getStatus();

        if ("BORRADOR".equals(status)) {
            logger.debug("Evento {} ya está en BORRADOR; sin cambios requeridos", eventId);
            return;
        }

        if ("PENDIENTE_PUBLICACION".equals(status) || "FINALIZADO".equals(status)) {
            throw new EventStateConflictException(
                    "El evento no puede ser despublicado desde estado " + status);
        }

        if ("PUBLICADO".equals(status)) {
            logger.debug("Evento {} está en PUBLICADO; procederá a llamar Ventas", eventId);
            return;
        }

        if ("ERROR_PUBLICACION".equals(status)) {
            logger.debug("Evento {} está en ERROR_PUBLICACION; procederá a cambiar a BORRADOR", eventId);
            return;
        }

        throw new EventStateConflictException("Estado del evento no válido para despublicación: " + status);
    }

    @Transactional
    public void unpublishFromError(String eventId, String userId, java.util.List<String> roles) {
        Event event = findAccessibleEventForUpdate(eventId, userId, roles);

        if (!("ERROR_PUBLICACION".equals(event.getStatus()))) {
            throw new EventStateConflictException(
                    "El evento debe estar en ERROR_PUBLICACION para usar esta operación");
        }

        event.setStatus("BORRADOR");
        event.setUpdatedAt(OffsetDateTime.now());
        eventRepository.save(event);

        logger.info("Evento {} transicionó de ERROR_PUBLICACION a BORRADOR", eventId);
    }

    public SalesCloseResponse callSalesClose(String eventId, Integer configurationVersion, String authorizationHeader) {
        logger.debug("Iniciando llamada HTTP a Ventas para evento {}", eventId);
        return salesCloseClient.close(eventId, configurationVersion, authorizationHeader);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void persistUnpublication(
            String eventId,
            String userId,
            java.util.List<String> roles,
            String originalStatus,
            Integer originalConfigurationVersion) {
        Event event = findAccessibleEventForUpdate(eventId, userId, roles);

        if (!("PUBLICADO".equals(event.getStatus()))) {
            throw new SalesCloseException(
                    "EVENT_STATE_CONFLICT",
                    "El evento cambió de estado concurrentemente");
        }

        if (!Objects.equals(event.getConfigurationVersion(), originalConfigurationVersion)) {
            throw new SalesCloseException(
                    "EVENT_CONFIGURATION_CONFLICT",
                    "La versión de configuración cambió concurrentemente");
        }

        event.setStatus("BORRADOR");
        event.setUpdatedAt(OffsetDateTime.now());
        eventRepository.save(event);
        // Salida del catálogo público, en la misma transacción REQUIRES_NEW que el cambio de estado.
        catalogInvalidationRecorder.record(eventId, CatalogInvalidationReason.EVENT_UNPUBLISHED);

        logger.info("Evento {} persistido en estado BORRADOR tras cierre de ventas exitoso", eventId);
    }

    private Event findAccessibleEvent(String eventId, String userId, java.util.List<String> roles) {
        Event event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new EventNotFoundException("Evento no encontrado: " + eventId));

        boolean isAdmin = roles.contains("ADMINISTRADOR");
        boolean isOwner = event.getOwnerId().equals(userId);

        if (!isAdmin && !isOwner) {
            throw new EventNotFoundException("Acceso denegado al evento: " + eventId);
        }

        return event;
    }

    private Event findAccessibleEventForUpdate(String eventId, String userId, java.util.List<String> roles) {
        Event event = eventRepository.findByEventIdForUpdate(eventId)
                .orElseThrow(() -> new EventNotFoundException("Evento no encontrado: " + eventId));

        boolean isAdmin = roles.contains("ADMINISTRADOR");
        boolean isOwner = event.getOwnerId().equals(userId);

        if (!isAdmin && !isOwner) {
            throw new EventNotFoundException("Acceso denegado al evento: " + eventId);
        }

        return event;
    }
}
