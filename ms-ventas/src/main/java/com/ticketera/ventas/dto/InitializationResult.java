package com.ticketera.ventas.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record InitializationResult(
        String eventId,
        Integer configurationVersion,
        String attemptId,
        String correlationId,
        Integer retryNumber,
        String status,
        String reason,
        String message) {
}
