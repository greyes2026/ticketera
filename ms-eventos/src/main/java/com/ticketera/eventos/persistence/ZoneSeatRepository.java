package com.ticketera.eventos.persistence;

import com.ticketera.eventos.domain.ZoneSeat;
import com.ticketera.eventos.domain.ZoneSeat.ZoneSeatId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ZoneSeatRepository extends JpaRepository<ZoneSeat, ZoneSeatId> {
    List<ZoneSeat> findByIdZoneId(UUID zoneId);

    @Modifying
    @Query("DELETE FROM ZoneSeat s WHERE s.id.zoneId IN (SELECT z.id FROM EventZone z WHERE z.eventId = :eventId)")
    void deleteByEventId(@Param("eventId") String eventId);
}
