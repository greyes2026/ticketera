package com.ticketera.eventos.domain;

import jakarta.persistence.*;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "zone_seats")
public class ZoneSeat implements Serializable {
    
    @EmbeddedId
    private ZoneSeatId id;
    
    public ZoneSeat() {}
    
    public ZoneSeat(UUID zoneId, Integer seatNumber) {
        this.id = new ZoneSeatId(zoneId, seatNumber);
    }
    
    public ZoneSeatId getId() {
        return id;
    }
    
    public void setId(ZoneSeatId id) {
        this.id = id;
    }
    
    @Embeddable
    public static class ZoneSeatId implements Serializable {
        @Column(name = "zone_id")
        private UUID zoneId;
        
        @Column(name = "seat_number")
        private Integer seatNumber;
        
        public ZoneSeatId() {}
        
        public ZoneSeatId(UUID zoneId, Integer seatNumber) {
            this.zoneId = zoneId;
            this.seatNumber = seatNumber;
        }
        
        public UUID getZoneId() {
            return zoneId;
        }
        
        public void setZoneId(UUID zoneId) {
            this.zoneId = zoneId;
        }
        
        public Integer getSeatNumber() {
            return seatNumber;
        }
        
        public void setSeatNumber(Integer seatNumber) {
            this.seatNumber = seatNumber;
        }
        
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            ZoneSeatId that = (ZoneSeatId) o;
            return Objects.equals(zoneId, that.zoneId) &&
                   Objects.equals(seatNumber, that.seatNumber);
        }
        
        @Override
        public int hashCode() {
            return Objects.hash(zoneId, seatNumber);
        }
    }
}
