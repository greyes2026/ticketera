package com.ticketera.recomendaciones.events;

import java.time.OffsetDateTime;
import java.util.List;

public record CatalogEvent(String eventId, String name, String description, String type, String categoryId,
        List<String> participants, OffsetDateTime startsAt, String location, String status) {
    public CatalogEvent {
        participants = List.copyOf(participants);
    }
}
