package com.ticketera.eventos.dto;

public record PublicationStatusResponse(
        String eventId,
        Integer configurationVersion,
        String status,
        String reason,
        String message) {
}
