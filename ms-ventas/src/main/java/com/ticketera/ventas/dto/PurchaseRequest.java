package com.ticketera.ventas.dto;

import java.util.List;

public class PurchaseRequest {
    private String eventId;
    private Integer configurationVersion;
    private List<SeatRequest> seats;
    private List<ZoneQuantityRequest> zones;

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

    public List<SeatRequest> getSeats() {
        return seats;
    }

    public void setSeats(List<SeatRequest> seats) {
        this.seats = seats;
    }

    public List<ZoneQuantityRequest> getZones() {
        return zones;
    }

    public void setZones(List<ZoneQuantityRequest> zones) {
        this.zones = zones;
    }

    public static class SeatRequest {
        private String zoneId;
        private Integer seatNumber;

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
    }

    public static class ZoneQuantityRequest {
        private String zoneId;
        private Integer quantity;

        public String getZoneId() {
            return zoneId;
        }

        public void setZoneId(String zoneId) {
            this.zoneId = zoneId;
        }

        public Integer getQuantity() {
            return quantity;
        }

        public void setQuantity(Integer quantity) {
            this.quantity = quantity;
        }
    }
}
