package com.ticketera.eventos.catalog;

import com.ticketera.eventos.dto.EventResponse;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Vista pública cacheable de un evento. Solo contiene los campos que hoy expone la respuesta
 * pública: nunca zonas, precios, butacas, capacidad ni configurationVersion.
 */
public record PublicEventView(
        String eventId,
        String name,
        String description,
        String type,
        String categoryId,
        List<String> participants,
        String startsAt,
        String location,
        String status) {

    static PublicEventView from(EventResponse response) {
        if (response.getZones() != null || response.getConfigurationVersion() != null) {
            throw new IllegalArgumentException("Solo se cachean vistas públicas del catálogo.");
        }
        return new PublicEventView(response.getEventId(), response.getName(), response.getDescription(),
                response.getType(), response.getCategoryId(), response.getParticipants(),
                response.getStartsAt(), response.getLocation(), response.getStatus());
    }

    EventResponse toResponse() {
        EventResponse response = new EventResponse();
        response.setEventId(eventId);
        response.setName(name);
        response.setDescription(description);
        response.setType(type);
        response.setCategoryId(categoryId);
        response.setParticipants(participants);
        response.setStartsAt(startsAt);
        response.setLocation(location);
        response.setStatus(status);
        return response;
    }

    /** El detalle público solo existe antes de startsAt, también cuando proviene de la caché. */
    boolean hasStartedAt(OffsetDateTime now) {
        return !OffsetDateTime.parse(startsAt).isAfter(now);
    }
}
