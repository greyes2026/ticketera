package com.ticketera.eventos.catalog;

import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.service.EventService;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * Carga, ante un miss, la generación y los datos públicos en una misma transacción de solo
 * lectura con REPEATABLE READ. En PostgreSQL todas sus sentencias ven el snapshot tomado en la
 * primera, y toda mutación del catálogo incrementa la generación en su propia transacción: por
 * eso los datos leídos corresponden exactamente a la generación devuelta, aun con un commit
 * concurrente. Los métodos de EventService se unen a esta transacción y conservan el mapeo vigente.
 */
@Component
public class PublicCatalogSnapshotLoader {

    private final CatalogGenerationReader generationReader;
    private final EventService eventService;
    private final EventRepository eventRepository;

    public PublicCatalogSnapshotLoader(
            CatalogGenerationReader generationReader,
            EventService eventService,
            EventRepository eventRepository) {
        this.generationReader = generationReader;
        this.eventService = eventService;
        this.eventRepository = eventRepository;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListSnapshot loadPublicList(int page, int size) {
        long generation = generationReader.current();
        // Sin usuario ni roles, EventService toma la rama pública: PUBLICADO y startsAt > now.
        Page<EventResponse> events = eventService.listEvents(page, size, null, null);
        return new ListSnapshot(generation, events);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DetailSnapshot loadDetail(String eventId) {
        long generation = generationReader.current();
        Optional<Event> found = eventRepository.findByEventId(eventId);
        if (found.isEmpty()) {
            return new DetailSnapshot(generation, null, null);
        }
        Event event = found.get();
        // Misma condición pública que EventService.getEventDetail, sin lanzar excepciones: una
        // excepción de un método transaccional marcaría este snapshot como rollback-only.
        if (!"PUBLICADO".equals(event.getStatus()) || !event.getStartsAt().isAfter(OffsetDateTime.now())) {
            return new DetailSnapshot(generation, event.getOwnerId(), null);
        }
        return new DetailSnapshot(generation, event.getOwnerId(), eventService.detailResponse(event, false));
    }

    public record ListSnapshot(long generation, Page<EventResponse> page) {
    }

    /** publicView es null si el evento no existe o no pertenece al conjunto público y futuro. */
    public record DetailSnapshot(long generation, String ownerId, EventResponse publicView) {
    }
}
