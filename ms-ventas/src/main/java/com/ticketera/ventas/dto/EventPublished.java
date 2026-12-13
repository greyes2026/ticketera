package com.ticketera.ventas.dto;

public class EventPublished {
    private String eventId;
    private Integer configurationVersion;
    private String activationAttemptId;
    private String correlationId;
    private Integer activationRetryNumber;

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

    public String getActivationAttemptId() {
        return activationAttemptId;
    }

    public void setActivationAttemptId(String activationAttemptId) {
        this.activationAttemptId = activationAttemptId;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public Integer getActivationRetryNumber() {
        return activationRetryNumber;
    }

    public void setActivationRetryNumber(Integer activationRetryNumber) {
        this.activationRetryNumber = activationRetryNumber;
    }
}
