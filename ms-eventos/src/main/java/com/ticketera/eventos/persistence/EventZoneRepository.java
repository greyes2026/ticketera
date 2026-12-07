package com.ticketera.eventos.persistence;

import com.ticketera.eventos.domain.EventZone;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface EventZoneRepository extends JpaRepository<EventZone, UUID> {
    List<EventZone> findByEventId(String eventId);

    @Modifying
    @Query("DELETE FROM EventZone z WHERE z.eventId = :eventId")
    void deleteByEventId(@Param("eventId") String eventId);
}
