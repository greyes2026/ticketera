package com.ticketera.eventos.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PublicationAcceptedResponse(
        String eventId,
        Integer configurationVersion,
        String attemptId,
        String status) {
}
