package com.ticketera.eventos.persistence;

import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.dto.EventCategory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EventRepository extends JpaRepository<Event, UUID> {
    Optional<Event> findByEventId(String eventId);

    // Incluye eventos históricos: no filtra por publicación, estado ni fecha.
    @Query("SELECT new com.ticketera.eventos.dto.EventCategory(e.eventId, e.categoryId) " +
           "FROM Event e WHERE e.eventId IN :eventIds")
    List<EventCategory> findCategoriesByEventIds(@Param("eventIds") Collection<String> eventIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Event e WHERE e.eventId = :eventId")
    Optional<Event> findByEventIdForUpdate(@Param("eventId") String eventId);

    @Modifying
    @Query("UPDATE Event e SET e.description = :description, e.updatedAt = :updatedAt WHERE e.eventId = :eventId")
    int updateDescription(@Param("eventId") String eventId,
                          @Param("description") String description,
                          @Param("updatedAt") OffsetDateTime updatedAt);
    
    @Query("SELECT e FROM Event e WHERE " +
           "e.ownerId = :ownerId " +
           "AND (" +
           "  (e.status IN ('BORRADOR', 'ERROR_PUBLICACION')) " +
           "  OR e.startsAt <= :now " +
           ") " +
           "ORDER BY e.startsAt ASC")
    Page<Event> findEventOwnerEvents(@Param("ownerId") String ownerId, @Param("now") OffsetDateTime now, Pageable pageable);
    
    @Query("SELECT e FROM Event e WHERE e.status = 'PUBLICADO' AND e.startsAt > :now ORDER BY e.startsAt ASC")
    Page<Event> findPublicPublishedEvents(@Param("now") OffsetDateTime now, Pageable pageable);
    
    @Query("SELECT e FROM Event e WHERE " +
           "(" +
           "  (e.ownerId = :ownerId " +
           "   AND (" +
           "     (e.status IN ('BORRADOR', 'ERROR_PUBLICACION')) " +
           "     OR e.startsAt <= :now " +
           "   )) " +
           "  OR (e.status = 'PUBLICADO' AND e.startsAt > :now) " +
           ") " +
           "ORDER BY e.startsAt ASC")
    Page<Event> findEventOwnerAndPublicEvents(@Param("ownerId") String ownerId, @Param("now") OffsetDateTime now, Pageable pageable);
}
