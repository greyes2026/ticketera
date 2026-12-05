package com.ticketera.eventos.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record SalesCloseRequest(
        @JsonProperty("configurationVersion")
        Integer configurationVersion
) {}
