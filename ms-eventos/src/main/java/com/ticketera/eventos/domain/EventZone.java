package com.ticketera.eventos.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.*;

@Entity
@Table(name = "event_zones")
public class EventZone {
    
    @Id
    private UUID id;
    
    @Column(nullable = false)
    private String eventId;
    
    @Column(nullable = false)
    private String zoneId;
    
    @Column(nullable = false)
    private String ticketType;
    
    private Integer capacity;
    
    @Column(nullable = false)
    private BigDecimal priceArs;
    
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "zone_id")
    private Set<ZoneSeat> seats = new HashSet<>();
    
    public EventZone() {}
    
    public EventZone(String eventId, String zoneId, String ticketType, BigDecimal priceArs) {
        this.id = UUID.randomUUID();
        this.eventId = eventId;
        this.zoneId = zoneId;
        this.ticketType = ticketType;
        this.priceArs = priceArs;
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
    
    public String getZoneId() {
        return zoneId;
    }
    
    public void setZoneId(String zoneId) {
        this.zoneId = zoneId;
    }
    
    public String getTicketType() {
        return ticketType;
    }
    
    public void setTicketType(String ticketType) {
        this.ticketType = ticketType;
    }
    
    public Integer getCapacity() {
        return capacity;
    }
    
    public void setCapacity(Integer capacity) {
        this.capacity = capacity;
    }
    
    public BigDecimal getPriceArs() {
        return priceArs;
    }
    
    public void setPriceArs(BigDecimal priceArs) {
        this.priceArs = priceArs;
    }
    
    public Set<ZoneSeat> getSeats() {
        return seats;
    }
    
    public void setSeats(Set<ZoneSeat> seats) {
        this.seats = seats;
    }
}
