package com.ticketera.recomendaciones.events;

import java.util.Map;

public record CategoryResolution(Status status, Map<String, String> categories) {
    public enum Status {
        NOT_REQUESTED, COMPLETE, INCOMPLETE, AUTH_ERROR, CLIENT_ERROR, SERVER_ERROR,
        HTTP_ERROR, CONNECTION_ERROR, INVALID_RESPONSE
    }

    public CategoryResolution {
        categories = Map.copyOf(categories);
        if (status != Status.COMPLETE && !categories.isEmpty()) {
            throw new IllegalArgumentException("No se permiten categorías parcialmente resueltas");
        }
    }
}
