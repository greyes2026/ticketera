package com.ticketera.recomendaciones.sales;

import com.fasterxml.jackson.databind.JsonNode;
import com.ticketera.recomendaciones.config.InternalHttpClientFactory;
import org.springframework.security.core.Authentication;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class SalesHistoryClient {
    private final RestClient client;
    private final String serviceToken;
    private final int maxEvents;

    public SalesHistoryClient(URI baseUrl, String serviceToken, SalesHistorySettings settings) {
        if (baseUrl == null || serviceToken == null || serviceToken.isBlank()) {
            throw new IllegalArgumentException("La URL y el token de servicio de Ventas son obligatorios");
        }
        this.client = InternalHttpClientFactory.create(baseUrl, settings.connectTimeout(), settings.readTimeout());
        this.serviceToken = serviceToken;
        this.maxEvents = settings.maxEvents();
    }

    public List<String> purchasedEvents(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication.getName() == null || authentication.getName().isBlank()
                || authentication.getAuthorities().stream()
                .noneMatch(authority -> "ROLE_CLIENTE".equals(authority.getAuthority()))) {
            throw new IllegalArgumentException("Se requiere un cliente autenticado");
        }

        JsonNode response;
        try {
            response = client.get()
                    .uri(builder -> builder.path("/api/v1/internal/clients/{clientId}/purchased-events")
                            .queryParam("maxEvents", maxEvents).build(authentication.getName()))
                    .header("X-Service-Token", serviceToken)
                    .retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(),
                            (request, result) -> { throw new SalesHistoryException(SalesHistoryException.Reason.HTTP); })
                    .body(JsonNode.class);
        } catch (ResourceAccessException e) {
            throw new SalesHistoryException(SalesHistoryException.Reason.CONNECTION);
        } catch (RestClientException e) {
            throw new SalesHistoryException(SalesHistoryException.Reason.INVALID_RESPONSE);
        }
        return validate(response);
    }

    private List<String> validate(JsonNode response) {
        JsonNode ids = response == null ? null : response.get("eventIds");
        if (ids == null || !ids.isArray() || ids.size() > 20) {
            throw new SalesHistoryException(SalesHistoryException.Reason.INVALID_RESPONSE);
        }
        List<String> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode id : ids) {
            if (!id.isTextual() || id.textValue().isEmpty() || !seen.add(id.textValue())) {
                throw new SalesHistoryException(SalesHistoryException.Reason.INVALID_RESPONSE);
            }
            result.add(id.textValue());
        }
        return List.copyOf(result);
    }
}
