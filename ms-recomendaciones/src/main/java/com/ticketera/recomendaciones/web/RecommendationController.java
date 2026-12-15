package com.ticketera.recomendaciones.web;

import com.ticketera.recomendaciones.events.CatalogEvent;
import com.ticketera.recomendaciones.service.RecommendationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
public class RecommendationController {
    private final RecommendationService service;

    public RecommendationController(RecommendationService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/recommendations")
    public RecommendationResponse recommendations(HttpServletRequest request) {
        String[] limits = request.getParameterValues("limit");
        int limit = 5;
        if (limits != null) {
            if (limits.length != 1) {
                throw invalidLimit();
            }
            try {
                limit = Integer.parseInt(limits[0]);
            } catch (NumberFormatException e) {
                throw invalidLimit();
            }
            if (limit < 1 || limit > 20) {
                throw invalidLimit();
            }
        }
        var result = service.recommend(limit);
        return new RecommendationResponse(result.source(), result.historyAvailable(),
                result.events().stream().map(RecommendationEvent::from).toList());
    }

    private ResponseStatusException invalidLimit() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "El límite debe estar entre 1 y 20");
    }

    public record RecommendationResponse(RecommendationService.Source source, boolean historyAvailable,
            List<RecommendationEvent> recommendations) {
    }

    public record RecommendationEvent(String eventId, String name, String description, String type,
            List<String> participants, OffsetDateTime startsAt, String location) {
        static RecommendationEvent from(CatalogEvent event) {
            return new RecommendationEvent(event.eventId(), event.name(), event.description(), event.type(),
                    event.participants(), event.startsAt(), event.location());
        }
    }
}
