package com.ticketera.eventos.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.*;

@Entity
@Table(name = "events")
public class Event {
    
    @Id
    private UUID id;
    
    @Column(name = "event_id", nullable = false, unique = true)
    private String eventId;
  
    @Column(nullable = false)
    private String name;
    
    @Column(nullable = false)
    private String description;
    
    @Column(nullable = false)
    private String type;
    
    @Column(nullable = false)
    private String categoryId;
    
    @Column(nullable = false)
    private String location;
    
    @Column(nullable = false)
    private OffsetDateTime startsAt;
    
    @Column(nullable = false)
    private String ownerId;
    
    @Column(nullable = false)
    private String status;
    
    private Integer configurationVersion;

    @Column(name = "activation_status")
    private String activationStatus;

    @Column(name = "activation_attempt_id")
    private String activationAttemptId;

    @Column(name = "activation_retry_number")
    private Integer activationRetryNumber;

    @Column(name = "activation_reason")
    private String activationReason;

    @Column(name = "activation_message", columnDefinition = "TEXT")
    private String activationMessage;
    
    @Column(nullable = false, updatable = false)
    private OffsetDateTime createdAt;
    
    @Column(nullable = false)
    private OffsetDateTime updatedAt;
    
    public Event() {}
    
    public Event(String eventId, String name, String description, String type, 
                 String categoryId, String location, OffsetDateTime startsAt, String ownerId) {
        this.id = UUID.randomUUID();
        this.eventId = eventId;
        this.name = name;
        this.description = description;
        this.type = type;
        this.categoryId = categoryId;
        this.location = location;
        this.startsAt = startsAt;
        this.ownerId = ownerId;
        this.status = "BORRADOR";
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
    
    public String getName() {
        return name;
    }
    
    public void setName(String name) {
        this.name = name;
    }
    
    public String getDescription() {
        return description;
    }
    
    public void setDescription(String description) {
        this.description = description;
    }
    
    public String getType() {
        return type;
    }
    
    public void setType(String type) {
        this.type = type;
    }
    
    public String getCategoryId() {
        return categoryId;
    }
    
    public void setCategoryId(String categoryId) {
        this.categoryId = categoryId;
    }
    
    public String getLocation() {
        return location;
    }
    
    public void setLocation(String location) {
        this.location = location;
    }
    
    public OffsetDateTime getStartsAt() {
        return startsAt;
    }
    
    public void setStartsAt(OffsetDateTime startsAt) {
        this.startsAt = startsAt;
    }
    
    public String getOwnerId() {
        return ownerId;
    }
    
    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }
    
    public String getStatus() {
        return status;
    }
    
    public void setStatus(String status) {
        this.status = status;
    }
    
    public Integer getConfigurationVersion() {
        return configurationVersion;
    }
    
    public void setConfigurationVersion(Integer configurationVersion) {
        this.configurationVersion = configurationVersion;
    }

    public String getActivationStatus() {
        return activationStatus;
    }

    public void setActivationStatus(String activationStatus) {
        this.activationStatus = activationStatus;
    }

    public String getActivationAttemptId() {
        return activationAttemptId;
    }

    public void setActivationAttemptId(String activationAttemptId) {
        this.activationAttemptId = activationAttemptId;
    }

    public Integer getActivationRetryNumber() {
        return activationRetryNumber;
    }

    public void setActivationRetryNumber(Integer activationRetryNumber) {
        this.activationRetryNumber = activationRetryNumber;
    }

    public String getActivationReason() {
        return activationReason;
    }

    public void setActivationReason(String activationReason) {
        this.activationReason = activationReason;
    }

    public String getActivationMessage() {
        return activationMessage;
    }

    public void setActivationMessage(String activationMessage) {
        this.activationMessage = activationMessage;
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
