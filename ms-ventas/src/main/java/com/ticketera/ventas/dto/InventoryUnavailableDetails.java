package com.ticketera.ventas.dto;

import java.util.List;

public class InventoryUnavailableDetails {
    private List<SeatConflict> seats;
    private List<ZoneConflict> zones;

    public InventoryUnavailableDetails(List<SeatConflict> seats, List<ZoneConflict> zones) {
        this.seats = seats;
        this.zones = zones;
    }

    public List<SeatConflict> getSeats() {
        return seats;
    }

    public void setSeats(List<SeatConflict> seats) {
        this.seats = seats;
    }

    public List<ZoneConflict> getZones() {
        return zones;
    }

    public void setZones(List<ZoneConflict> zones) {
        this.zones = zones;
    }

    public static class SeatConflict {
        private String zoneId;
        private Integer seatNumber;

        public SeatConflict(String zoneId, Integer seatNumber) {
            this.zoneId = zoneId;
            this.seatNumber = seatNumber;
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
    }

    public static class ZoneConflict {
        private String zoneId;
        private Integer requestedQuantity;
        private Integer availableQuantity;

        public ZoneConflict(String zoneId, Integer requestedQuantity, Integer availableQuantity) {
            this.zoneId = zoneId;
            this.requestedQuantity = requestedQuantity;
            this.availableQuantity = availableQuantity;
        }

        public String getZoneId() {
            return zoneId;
        }

        public void setZoneId(String zoneId) {
            this.zoneId = zoneId;
        }

        public Integer getRequestedQuantity() {
            return requestedQuantity;
        }

        public void setRequestedQuantity(Integer requestedQuantity) {
            this.requestedQuantity = requestedQuantity;
        }

        public Integer getAvailableQuantity() {
            return availableQuantity;
        }

        public void setAvailableQuantity(Integer availableQuantity) {
            this.availableQuantity = availableQuantity;
        }
    }
}
