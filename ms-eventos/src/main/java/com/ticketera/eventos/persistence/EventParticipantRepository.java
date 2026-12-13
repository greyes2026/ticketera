package com.ticketera.eventos.persistence;

import com.ticketera.eventos.domain.EventParticipant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EventParticipantRepository extends JpaRepository<EventParticipant, EventParticipant.EventParticipantId> {
    List<EventParticipant> findById_EventId(String eventId);
    void deleteById_EventId(String eventId);
}
