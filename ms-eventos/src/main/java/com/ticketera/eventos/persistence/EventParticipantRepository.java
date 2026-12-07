package com.ticketera.eventos.persistence;

import com.ticketera.eventos.domain.EventParticipant;
import com.ticketera.eventos.domain.EventParticipant.EventParticipantId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface EventParticipantRepository extends JpaRepository<EventParticipant, EventParticipantId> {
    List<EventParticipant> findByIdEventId(String eventId);

    @Modifying
    @Query("DELETE FROM EventParticipant p WHERE p.id.eventId = :eventId")
    void deleteByEventId(@Param("eventId") String eventId);
}
