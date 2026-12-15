package com.ticketera.recomendaciones.service;

import com.ticketera.recomendaciones.events.CategoryResolution;
import com.ticketera.recomendaciones.events.CatalogEvent;
import com.ticketera.recomendaciones.events.EventCatalogClient;
import com.ticketera.recomendaciones.events.EventCategoriesClient;
import com.ticketera.recomendaciones.sales.SalesHistoryClient;
import com.ticketera.recomendaciones.sales.SalesHistoryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class RecommendationService {
    private static final Logger log = LoggerFactory.getLogger(RecommendationService.class);
    private final SalesHistoryClient salesHistoryClient;
    private final EventCategoriesClient eventCategoriesClient;
    private final EventCatalogClient eventCatalogClient;
    private final Clock clock;

    @Autowired
    public RecommendationService(SalesHistoryClient salesHistoryClient, EventCategoriesClient eventCategoriesClient,
            EventCatalogClient eventCatalogClient) {
        this(salesHistoryClient, eventCategoriesClient, eventCatalogClient, Clock.systemUTC());
    }

    RecommendationService(SalesHistoryClient salesHistoryClient, EventCategoriesClient eventCategoriesClient,
            EventCatalogClient eventCatalogClient, Clock clock) {
        this.salesHistoryClient = salesHistoryClient;
        this.eventCategoriesClient = eventCategoriesClient;
        this.eventCatalogClient = eventCatalogClient;
        this.clock = clock;
    }

    public List<String> purchasedEvents() {
        return salesHistoryClient.purchasedEvents(SecurityContextHolder.getContext().getAuthentication());
    }

    public HistoryCategories historyCategories() {
        List<String> eventIds = purchasedEvents();
        CategoryResolution resolution = eventIds.isEmpty()
                ? new CategoryResolution(CategoryResolution.Status.NOT_REQUESTED, Map.of())
                : eventCategoriesClient.resolve(eventIds);
        return new HistoryCategories(eventIds, resolution);
    }

    public record HistoryCategories(List<String> eventIds, CategoryResolution resolution) {
    }

    public Sources loadSources() {
        Optional<HistoryCategories> history;
        Optional<SalesHistoryException.Reason> historyFailure;
        try {
            history = Optional.of(historyCategories());
            historyFailure = Optional.empty();
        } catch (SalesHistoryException e) {
            log.warn("No se pudo obtener el historial de Ventas: {}", e.reason());
            history = Optional.empty();
            historyFailure = Optional.of(e.reason());
        }
        return new Sources(history, historyFailure, eventCatalogClient.fetchAll());
    }

    public record Sources(Optional<HistoryCategories> history, Optional<SalesHistoryException.Reason> historyFailure,
            List<CatalogEvent> events) {
    }

    public Optional<List<CatalogEvent>> personalized(int limit) {
        validateLimit(limit);
        Sources sources = loadSources();
        return personalized(sources, eligibleEvents(sources), limit);
    }

    private Optional<List<CatalogEvent>> personalized(Sources sources, List<CatalogEvent> eligible, int limit) {
        if (sources.history().isEmpty()) {
            return Optional.empty();
        }
        HistoryCategories history = sources.history().orElseThrow();
        if (history.eventIds().isEmpty() || history.resolution().status() != CategoryResolution.Status.COMPLETE) {
            return Optional.empty();
        }

        Set<String> preferences = Set.copyOf(history.resolution().categories().values());
        List<ScoredEvent> scored = eligible.stream()
                .map(event -> new ScoredEvent(event, preferences.contains(event.categoryId())))
                .sorted(Comparator.comparing(ScoredEvent::matched).reversed()
                        .thenComparing(scoredEvent -> scoredEvent.event().startsAt().toInstant())
                        .thenComparing(scoredEvent -> scoredEvent.event().eventId()))
                .toList();
        if (scored.isEmpty() || !scored.getFirst().matched()) {
            return Optional.empty();
        }
        return Optional.of(scored.stream().limit(limit).map(ScoredEvent::event).toList());
    }

    public FallbackResult fallback(int limit) {
        validateLimit(limit);
        Sources sources = loadSources();
        return fallback(sources, eligibleEvents(sources), limit);
    }

    private FallbackResult fallback(Sources sources, List<CatalogEvent> eligible, int limit) {
        List<CatalogEvent> events = eligible.stream()
                .sorted(Comparator.comparing((CatalogEvent event) -> event.startsAt().toInstant())
                        .thenComparing(CatalogEvent::eventId))
                .limit(limit)
                .toList();
        return new FallbackResult(sources.history().isPresent(), events);
    }

    public RecommendationResult recommend(int limit) {
        validateLimit(limit);
        Sources sources = loadSources();
        List<CatalogEvent> eligible = eligibleEvents(sources);
        Optional<List<CatalogEvent>> personalized = personalized(sources, eligible, limit);
        if (personalized.isPresent()) {
            return new RecommendationResult(Source.PERSONALIZED, true, personalized.orElseThrow());
        }
        FallbackResult fallback = fallback(sources, eligible, limit);
        return new RecommendationResult(Source.FALLBACK, fallback.historyAvailable(), fallback.events());
    }

    public enum Source {
        PERSONALIZED, FALLBACK
    }

    public record RecommendationResult(Source source, boolean historyAvailable, List<CatalogEvent> events) {
    }

    public record FallbackResult(boolean historyAvailable, List<CatalogEvent> events) {
    }

    private void validateLimit(int limit) {
        if (limit < 1 || limit > 20) {
            throw new IllegalArgumentException("El límite debe estar entre 1 y 20");
        }
    }

    private List<CatalogEvent> eligibleEvents(Sources sources) {
        Instant now = clock.instant();
        Set<String> purchased = sources.history()
                .map(history -> Set.copyOf(history.eventIds()))
                .orElseGet(Set::of);
        return sources.events().stream()
                .filter(event -> event.startsAt().toInstant().isAfter(now))
                .filter(event -> !purchased.contains(event.eventId()))
                .toList();
    }

    private record ScoredEvent(CatalogEvent event, boolean matched) {
    }
}
