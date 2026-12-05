package com.ticketera.eventos.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "outbox")
public class Outbox {
    
    @Id
    private UUID id;
    
    @Column(nullable = false)
    private String eventId;
    
    @Column(nullable = false)
    private String correlationId;
    
    @Column(nullable = false)
    private String messageType;
    
    @Column(nullable = false)
    private String routingKey;
    
    @Column(nullable = false, columnDefinition = "TEXT")
    private String messagePayload;
    
    @Column(nullable = false)
    private Boolean published;
    
    @Column(nullable = false, updatable = false)
    private OffsetDateTime createdAt;
    
    private OffsetDateTime publishedAt;
    
    public Outbox() {}
    
    public Outbox(String eventId, String correlationId, String messageType, 
                 String routingKey, String messagePayload) {
        this.id = UUID.randomUUID();
        this.eventId = eventId;
        this.correlationId = correlationId;
        this.messageType = messageType;
        this.routingKey = routingKey;
        this.messagePayload = messagePayload;
        this.published = false;
        this.createdAt = OffsetDateTime.now();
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
    
    public String getCorrelationId() {
        return correlationId;
    }
    
    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }
    
    public String getMessageType() {
        return messageType;
    }
    
    public void setMessageType(String messageType) {
        this.messageType = messageType;
    }
    
    public String getRoutingKey() {
        return routingKey;
    }
    
    public void setRoutingKey(String routingKey) {
        this.routingKey = routingKey;
    }
    
    public String getMessagePayload() {
        return messagePayload;
    }
    
    public void setMessagePayload(String messagePayload) {
        this.messagePayload = messagePayload;
    }
    
    public Boolean getPublished() {
        return published;
    }
    
    public void setPublished(Boolean published) {
        this.published = published;
    }
    
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
    
    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
    
    public OffsetDateTime getPublishedAt() {
        return publishedAt;
    }
    
    public void setPublishedAt(OffsetDateTime publishedAt) {
        this.publishedAt = publishedAt;
    }
}
