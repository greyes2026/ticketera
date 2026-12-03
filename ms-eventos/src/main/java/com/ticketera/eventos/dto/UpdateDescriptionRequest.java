package com.ticketera.eventos.dto;

import com.fasterxml.jackson.databind.JsonNode;

public record UpdateDescriptionRequest(JsonNode description) {
}
