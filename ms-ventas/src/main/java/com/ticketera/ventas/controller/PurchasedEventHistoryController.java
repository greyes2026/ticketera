package com.ticketera.ventas.controller;

import com.ticketera.ventas.dto.ErrorResponse;
import com.ticketera.ventas.service.PurchasedEventHistoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class PurchasedEventHistoryController {
    private final PurchasedEventHistoryService service;

    public PurchasedEventHistoryController(PurchasedEventHistoryService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/internal/clients/{clientId}/purchased-events")
    public ResponseEntity<?> purchasedEvents(@PathVariable String clientId,
            @RequestParam(required = false) String maxEvents) {
        final int limit;
        try {
            limit = maxEvents == null ? 5 : Integer.parseInt(maxEvents);
        } catch (NumberFormatException e) {
            return invalidRequest();
        }
        if (limit < 1 || limit > 20) {
            return invalidRequest();
        }

        return ResponseEntity.ok(new HistoryResponse(service.findEventIds(clientId, limit)));
    }

    private ResponseEntity<ErrorResponse> invalidRequest() {
        return ResponseEntity.badRequest()
                .body(new ErrorResponse("INVALID_REQUEST", "Solicitud inválida.", ""));
    }

    private record HistoryResponse(List<String> eventIds) {
    }
}
