package com.ticketera.ventas.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "inventory_zones", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"event_id", "configuration_version", "zone_id"})
})
public class InventoryZone {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "inventory_id", nullable = false)
    private InventoryConfiguration inventoryConfiguration;

    @Column(name = "event_id", nullable = false)
    private String eventId;

    @Column(name = "configuration_version", nullable = false)
    private Integer configurationVersion;

    @Column(name = "zone_id", nullable = false)
    private String zoneId;

    @Column(name = "price_ars", nullable = false, precision = 19, scale = 2)
    private BigDecimal priceARS;

    @Column(name = "zone_type", nullable = false, length = 50)
    private String zoneType;

    @Column(name = "capacity")
    private Integer capacity;

    @Column(name = "available_capacity")
    private Integer availableCapacity;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @OneToMany(mappedBy = "zone", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<NumberedSeat> seats = new HashSet<>();

    @PrePersist
    protected void onCreate() {
        createdAt = OffsetDateTime.now();
        updatedAt = OffsetDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }

    // Getters and Setters
    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public InventoryConfiguration getInventoryConfiguration() {
        return inventoryConfiguration;
    }

    public void setInventoryConfiguration(InventoryConfiguration inventoryConfiguration) {
        this.inventoryConfiguration = inventoryConfiguration;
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

    public String getZoneId() {
        return zoneId;
    }

    public void setZoneId(String zoneId) {
        this.zoneId = zoneId;
    }

    public BigDecimal getPriceARS() {
        return priceARS;
    }

    public void setPriceARS(BigDecimal priceARS) {
        this.priceARS = priceARS;
    }

    public String getZoneType() {
        return zoneType;
    }

    public void setZoneType(String zoneType) {
        this.zoneType = zoneType;
    }

    public Integer getCapacity() {
        return capacity;
    }

    public void setCapacity(Integer capacity) {
        this.capacity = capacity;
    }

    public Integer getAvailableCapacity() {
        return availableCapacity;
    }

    public void setAvailableCapacity(Integer availableCapacity) {
        this.availableCapacity = availableCapacity;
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

    public Set<NumberedSeat> getSeats() {
        return seats;
    }

    public void setSeats(Set<NumberedSeat> seats) {
        this.seats = seats;
    }
}
