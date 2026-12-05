package com.ticketera.ventas.dto;

import java.math.BigDecimal;
import java.util.List;

public class AvailabilityResponse {
    private String eventId;
    private Integer configurationVersion;
    private List<SeatInfo> seats;
    private List<ZoneInfo> zones;

    public AvailabilityResponse() {
    }

    public AvailabilityResponse(String eventId, Integer configurationVersion, List<SeatInfo> seats, List<ZoneInfo> zones) {
        this.eventId = eventId;
        this.configurationVersion = configurationVersion;
        this.seats = seats;
        this.zones = zones;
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

    public List<SeatInfo> getSeats() {
        return seats;
    }

    public void setSeats(List<SeatInfo> seats) {
        this.seats = seats;
    }

    public List<ZoneInfo> getZones() {
        return zones;
    }

    public void setZones(List<ZoneInfo> zones) {
        this.zones = zones;
    }

    public static class SeatInfo {
        private String zoneId;
        private Integer seatNumber;
        private BigDecimal price;

        public SeatInfo() {
        }

        public SeatInfo(String zoneId, Integer seatNumber, BigDecimal price) {
            this.zoneId = zoneId;
            this.seatNumber = seatNumber;
            this.price = price;
        }

        public String getZoneId() {
            return zoneId;
        }

        public void setZoneId(String zoneId) {
            this.zoneId = zoneId;
        }

        public Integer getSeatNumber() {
            return seatNumber;
        }

        public void setSeatNumber(Integer seatNumber) {
            this.seatNumber = seatNumber;
        }

        public BigDecimal getPrice() {
            return price;
        }

        public void setPrice(BigDecimal price) {
            this.price = price;
        }
    }

    public static class ZoneInfo {
        private String zoneId;
        private Integer availableQuantity;
        private BigDecimal price;

        public ZoneInfo() {
        }

        public ZoneInfo(String zoneId, Integer availableQuantity, BigDecimal price) {
            this.zoneId = zoneId;
            this.availableQuantity = availableQuantity;
            this.price = price;
        }

        public String getZoneId() {
            return zoneId;
        }

        public void setZoneId(String zoneId) {
            this.zoneId = zoneId;
        }

        public Integer getAvailableQuantity() {
            return availableQuantity;
        }

        public void setAvailableQuantity(Integer availableQuantity) {
            this.availableQuantity = availableQuantity;
        }

        public BigDecimal getPrice() {
            return price;
        }

        public void setPrice(BigDecimal price) {
            this.price = price;
        }
    }
}
