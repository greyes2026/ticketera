package com.ticketera.ventas.dto;

import java.util.List;

public class PurchaseResponse {
    private String purchaseId;
    private String purchasedAt;
    private String totalPaid;
    private List<TicketResponse> tickets;

    public PurchaseResponse(String purchaseId, String purchasedAt, String totalPaid, List<TicketResponse> tickets) {
        this.purchaseId = purchaseId;
        this.purchasedAt = purchasedAt;
        this.totalPaid = totalPaid;
        this.tickets = tickets;
    }

    public String getPurchaseId() {
        return purchaseId;
    }

    public void setPurchaseId(String purchaseId) {
        this.purchaseId = purchaseId;
    }

    public String getPurchasedAt() {
        return purchasedAt;
    }

    public void setPurchasedAt(String purchasedAt) {
        this.purchasedAt = purchasedAt;
    }

    public String getTotalPaid() {
        return totalPaid;
    }

    public void setTotalPaid(String totalPaid) {
        this.totalPaid = totalPaid;
    }

    public List<TicketResponse> getTickets() {
        return tickets;
    }

    public void setTickets(List<TicketResponse> tickets) {
        this.tickets = tickets;
    }

    public static class TicketResponse {
        private String ticketId;
        private String eventName;
        private String eventDateTime;
        private String location;
        private String zoneId;
        private Integer seatNumber;
        private String pricePaid;

        public TicketResponse(String ticketId, String eventName, String eventDateTime, String location,
                            String zoneId, Integer seatNumber, String pricePaid) {
            this.ticketId = ticketId;
            this.eventName = eventName;
            this.eventDateTime = eventDateTime;
            this.location = location;
            this.zoneId = zoneId;
            this.seatNumber = seatNumber;
            this.pricePaid = pricePaid;
        }

        public String getTicketId() {
            return ticketId;
        }

        public void setTicketId(String ticketId) {
            this.ticketId = ticketId;
        }

        public String getEventName() {
            return eventName;
        }

        public void setEventName(String eventName) {
            this.eventName = eventName;
        }

        public String getEventDateTime() {
            return eventDateTime;
        }

        public void setEventDateTime(String eventDateTime) {
            this.eventDateTime = eventDateTime;
        }

        public String getLocation() {
            return location;
        }

        public void setLocation(String location) {
            this.location = location;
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

        public String getPricePaid() {
            return pricePaid;
        }

        public void setPricePaid(String pricePaid) {
            this.pricePaid = pricePaid;
        }
    }
}
