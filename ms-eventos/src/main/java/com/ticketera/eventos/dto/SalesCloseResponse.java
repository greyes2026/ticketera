package com.ticketera.eventos.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record SalesCloseResponse(
        @JsonProperty("status")
        String status,
        @JsonProperty("eventId")
        String eventId,
        @JsonProperty("configurationVersion")
        Integer configurationVersion
) {}
