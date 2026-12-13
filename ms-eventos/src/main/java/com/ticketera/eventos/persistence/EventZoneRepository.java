package com.ticketera.eventos.persistence;

import com.ticketera.eventos.domain.EventZone;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface EventZoneRepository extends JpaRepository<EventZone, UUID> {
    List<EventZone> findByEventId(String eventId);
    void deleteByEventId(String eventId);
}
