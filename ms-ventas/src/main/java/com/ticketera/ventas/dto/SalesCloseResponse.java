package com.ticketera.ventas.dto;

public class SalesCloseResponse {
    private String eventId;
    private Integer configurationVersion;
    private String status;

    public SalesCloseResponse(String eventId, Integer configurationVersion, String status) {
        this.eventId = eventId;
        this.configurationVersion = configurationVersion;
        this.status = status;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public Integer getConfigurationVersion() {
        return configurationVersion;
    }

    public void setConfigurationVersion(Integer configurationVersion) {
        this.configurationVersion = configurationVersion;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
