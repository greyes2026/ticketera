package com.ticketera.eventos.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "event_publications")
public class EventPublication {

    public static final String PENDING = "PENDING";
    public static final String SUCCESS = "SUCCESS";
    public static final String REJECTED = "REJECTED";
    public static final String TECHNICAL_ERROR = "TECHNICAL_ERROR";
    public static final String TIMEOUT = "TIMEOUT";
    
    @Id
    private UUID id;
    
    @Column(nullable = false)
    private String eventId;
    
    @Column(nullable = false)
    private Integer configurationVersion;
    
    @Column(nullable = false)
    private String attemptId;
    
    @Column(nullable = false)
    private String correlationId;
    
    @Column(nullable = false)
    private Integer retryNumber;
    
    @Column(nullable = false)
    private String status;
    
    private String reason;
    
    private String message;
    
    @Column(nullable = false, updatable = false)
    private OffsetDateTime createdAt;
    
    @Column(nullable = false)
    private OffsetDateTime updatedAt;
    
    public EventPublication() {}
    
    public EventPublication(String eventId, Integer configurationVersion, String attemptId,
                           String correlationId, Integer retryNumber, String status) {
        this.id = UUID.randomUUID();
        this.eventId = eventId;
        this.configurationVersion = configurationVersion;
        this.attemptId = attemptId;
        this.correlationId = correlationId;
        this.retryNumber = retryNumber;
        this.status = status;
        this.createdAt = OffsetDateTime.now();
        this.updatedAt = OffsetDateTime.now();
    }
    
    public UUID getId() {
        return id;
    }
    
    public void setId(UUID id) {
        this.id = id;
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
    
    public String getAttemptId() {
        return attemptId;
    }
    
    public void setAttemptId(String attemptId) {
        this.attemptId = attemptId;
    }
    
    public String getCorrelationId() {
        return correlationId;
    }
    
    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }
    
    public Integer getRetryNumber() {
        return retryNumber;
    }
    
    public void setRetryNumber(Integer retryNumber) {
        this.retryNumber = retryNumber;
    }
    
    public String getStatus() {
        return status;
    }
    
    public void setStatus(String status) {
        this.status = status;
    }
    
    public String getReason() {
        return reason;
    }
    
    public void setReason(String reason) {
        this.reason = reason;
    }
    
    public String getMessage() {
        return message;
    }
    
    public void setMessage(String message) {
        this.message = message;
    }
    
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
    
    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
    
    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
    
    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
