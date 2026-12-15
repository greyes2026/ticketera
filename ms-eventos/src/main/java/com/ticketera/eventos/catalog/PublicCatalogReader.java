package com.ticketera.eventos.catalog;

import com.ticketera.eventos.catalog.PublicCatalogCache.CachedEventDetail;
import com.ticketera.eventos.catalog.PublicCatalogCache.CachedEventPage;
import com.ticketera.eventos.catalog.PublicCatalogCache.Lookup;
import com.ticketera.eventos.catalog.PublicCatalogSnapshotLoader.DetailSnapshot;
import com.ticketera.eventos.catalog.PublicCatalogSnapshotLoader.ListSnapshot;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.InvalidRequestException;
import com.ticketera.eventos.service.EventService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Cache-Aside del catálogo público (tarea 2.5). Solo cachea las vistas públicas del listado y del
 * detalle; las respuestas de administrador y dueño se delegan sin cambios a EventService.
 * Cada lookup usa la generación leída en PostgreSQL inmediatamente antes, incluso en un hit.
 */
@Component
public class PublicCatalogReader {

    private final EventService eventService;
    private final CatalogCacheSettings settings;
    private final CatalogGenerationReader generationReader;
    private final PublicCatalogSnapshotLoader snapshotLoader;
    private final PublicCatalogCache cache;
    private final Clock clock;

    @Autowired
    public PublicCatalogReader(
            EventService eventService,
            CatalogCacheSettings settings,
            CatalogGenerationReader generationReader,
            PublicCatalogSnapshotLoader snapshotLoader,
            PublicCatalogCache cache) {
        this(eventService, settings, generationReader, snapshotLoader, cache, Clock.systemDefaultZone());
    }

    PublicCatalogReader(
            EventService eventService,
            CatalogCacheSettings settings,
            CatalogGenerationReader generationReader,
            PublicCatalogSnapshotLoader snapshotLoader,
            PublicCatalogCache cache,
            Clock clock) {
        this.eventService = eventService;
        this.settings = settings;
        this.generationReader = generationReader;
        this.snapshotLoader = snapshotLoader;
        this.cache = cache;
        this.clock = clock;
    }

    public Page<EventResponse> listEvents(Integer page, Integer size, String userId, List<String> roles) {
        if (!settings.enabled() || isAdministrator(roles) || (userId != null && hasRole(roles, "EVENT_OWNER"))) {
            // Mismas ramas privadas que EventService.listEvents: no se cachean.
            return eventService.listEvents(page, size, userId, roles);
        }
        if (page == null || page < 1 || size == null || size < 1) {
            throw new InvalidRequestException("Solicitud inválida.");
        }

        long generation = generationReader.current();
        Lookup<CachedEventPage> lookup =
                cache.get(CatalogCacheKeys.listKey(generation, page, size), CachedEventPage.class);
        if (lookup.state() == Lookup.State.HIT) {
            CachedEventPage cached = lookup.value();
            List<EventResponse> content = cached.content().stream().map(PublicEventView::toResponse).toList();
            return new PageImpl<>(content, publicPageable(page, size), cached.totalElements());
        }

        ListSnapshot snapshot = snapshotLoader.loadPublicList(page, size);
        if (lookup.state() == Lookup.State.MISS) {
            // Escritura tras cerrar la transacción, bajo la generación del snapshot y no la del lookup.
            List<PublicEventView> content = snapshot.page().getContent().stream().map(PublicEventView::from).toList();
            cache.put(CatalogCacheKeys.listKey(snapshot.generation(), page, size),
                    new CachedEventPage(content, snapshot.page().getTotalElements()),
                    CatalogCacheSettings.LIST_TTL);
        }
        return snapshot.page();
    }

    public EventResponse getEventDetail(String eventId, String userId, List<String> roles) {
        if (!settings.enabled() || isAdministrator(roles)) {
            return eventService.getEventDetail(eventId, userId, roles);
        }

        long generation = generationReader.current();
        Lookup<CachedEventDetail> lookup =
                cache.get(CatalogCacheKeys.detailKey(generation, eventId), CachedEventDetail.class);
        if (lookup.state() == Lookup.State.HIT) {
            CachedEventDetail cached = lookup.value();
            if (isOwner(userId, cached.ownerId())) {
                // Vista privada vigente, también después de startsAt.
                return eventService.getEventDetail(eventId, userId, roles);
            }
            if (cached.event().hasStartedAt(OffsetDateTime.now(clock))) {
                throw new EventNotFoundException("Evento no encontrado.");
            }
            return cached.event().toResponse();
        }

        DetailSnapshot snapshot = snapshotLoader.loadDetail(eventId);
        if (isOwner(userId, snapshot.ownerId())) {
            return eventService.getEventDetail(eventId, userId, roles);
        }
        if (snapshot.publicView() == null) {
            // Inexistente, no publicado o ya iniciado: 404 sin cachear.
            throw new EventNotFoundException("Evento no encontrado.");
        }
        if (lookup.state() == Lookup.State.MISS) {
            cache.put(CatalogCacheKeys.detailKey(snapshot.generation(), eventId),
                    new CachedEventDetail(PublicEventView.from(snapshot.publicView()), snapshot.ownerId()),
                    settings.detailTtl());
        }
        return snapshot.publicView();
    }

    private static Pageable publicPageable(int page, int size) {
        return PageRequest.of(page - 1, size, Sort.by("startsAt").ascending());
    }

    private static boolean isOwner(String userId, String ownerId) {
        return userId != null && Objects.equals(userId, ownerId);
    }

    private static boolean isAdministrator(List<String> roles) {
        return hasRole(roles, "ADMINISTRADOR");
    }

    private static boolean hasRole(List<String> roles, String role) {
        return roles != null && roles.contains(role);
    }
}
