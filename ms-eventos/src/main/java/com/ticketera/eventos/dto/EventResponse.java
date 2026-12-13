package com.ticketera.eventos.dto;

import java.util.List;

public class EventResponse {
    private String eventId;
    private String name;
    private String description;
    private String type;
    private String categoryId;
    private List<String> participants;
    private String startsAt;
    private String location;
    private String status;
    private Integer configurationVersion;
    private List<ZoneResponse> zones;
    
    public EventResponse() {}
    
    public EventResponse(String eventId, String status) {
        this.eventId = eventId;
        this.status = status;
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
    
    public List<String> getParticipants() {
        return participants;
    }
    
    public void setParticipants(List<String> participants) {
        this.participants = participants;
    }
    
    public String getStartsAt() {
        return startsAt;
    }
    
    public void setStartsAt(String startsAt) {
        this.startsAt = startsAt;
    }
    
    public String getLocation() {
        return location;
    }
    
    public void setLocation(String location) {
        this.location = location;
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
    
    public List<ZoneResponse> getZones() {
        return zones;
    }
    
    public void setZones(List<ZoneResponse> zones) {
        this.zones = zones;
    }
    
    public static class ZoneResponse {
        private String zoneId;
        private String priceARS;
        private String type;
        private List<Integer> seatNumbers;
        private Integer capacity;
        
        public String getZoneId() {
            return zoneId;
        }
        
        public void setZoneId(String zoneId) {
            this.zoneId = zoneId;
        }
        
        public String getPriceARS() {
            return priceARS;
        }
        
        public void setPriceARS(String priceARS) {
            this.priceARS = priceARS;
        }
        
        public String getType() {
            return type;
        }
        
        public void setType(String type) {
            this.type = type;
        }
        
        public List<Integer> getSeatNumbers() {
            return seatNumbers;
        }
        
        public void setSeatNumbers(List<Integer> seatNumbers) {
            this.seatNumbers = seatNumbers;
        }
        
        public Integer getCapacity() {
            return capacity;
        }
        
        public void setCapacity(Integer capacity) {
            this.capacity = capacity;
        }
    }
}
