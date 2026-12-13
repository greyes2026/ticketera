package com.ticketera.eventos.domain;

import jakarta.persistence.*;
import java.io.Serializable;
import java.util.Objects;

@Entity
@Table(name = "event_participants")
public class EventParticipant implements Serializable {
    
    @EmbeddedId
    private EventParticipantId id;
    
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "participant_id", insertable = false, updatable = false)
    private Participant participant;
    
    public EventParticipant() {}
    
    public EventParticipant(String eventId, Participant participant) {
        this.id = new EventParticipantId(eventId, participant.getId());
        this.participant = participant;
    }
    
    public EventParticipantId getId() {
        return id;
    }
    
    public void setId(EventParticipantId id) {
        this.id = id;
    }
    
    public Participant getParticipant() {
        return participant;
    }
    
    public void setParticipant(Participant participant) {
        this.participant = participant;
    }
    
    @Embeddable
    public static class EventParticipantId implements Serializable {
        @Column(name = "event_id")
        private String eventId;
        
        @Column(name = "participant_id")
        private java.util.UUID participantId;
        
        public EventParticipantId() {}
        
        public EventParticipantId(String eventId, java.util.UUID participantId) {
            this.eventId = eventId;
            this.participantId = participantId;
        }
        
        public String getEventId() {
            return eventId;
        }
        
        public void setEventId(String eventId) {
            this.eventId = eventId;
        }
        
        public java.util.UUID getParticipantId() {
            return participantId;
        }
        
        public void setParticipantId(java.util.UUID participantId) {
            this.participantId = participantId;
        }
        
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            EventParticipantId that = (EventParticipantId) o;
            return Objects.equals(eventId, that.eventId) &&
                   Objects.equals(participantId, that.participantId);
        }
        
        @Override
        public int hashCode() {
            return Objects.hash(eventId, participantId);
        }
    }
}
