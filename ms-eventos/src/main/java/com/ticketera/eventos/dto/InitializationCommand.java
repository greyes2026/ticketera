package com.ticketera.eventos.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record InitializationCommand(
        String eventId,
        Integer configurationVersion,
        String attemptId,
        String correlationId,
        Integer retryNumber,
        EventData event,
        List<ZoneData> zones) {

    public record EventData(String name, String startsAt, String location) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ZoneData(
            String zoneId,
            String priceARS,
            String type,
            List<Integer> seatNumbers,
            Integer capacity) {
    }
}
