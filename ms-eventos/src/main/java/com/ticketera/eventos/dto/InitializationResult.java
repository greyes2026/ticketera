package com.ticketera.eventos.dto;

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
