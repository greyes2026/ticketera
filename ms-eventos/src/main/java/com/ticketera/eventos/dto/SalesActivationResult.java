package com.ticketera.eventos.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record SalesActivationResult(
        String eventId,
        Integer configurationVersion,
        String activationAttemptId,
        String correlationId,
        Integer activationRetryNumber,
        String status,
        String reason,
        String message) {
}
