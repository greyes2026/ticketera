package com.ticketera.eventos.persistence;

import com.ticketera.eventos.domain.Outbox;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;
import java.time.OffsetDateTime;

public interface OutboxRepository extends JpaRepository<Outbox, UUID> {
    List<Outbox> findByPublishedFalseOrderByCreatedAt();
    
    List<Outbox> findByEventIdAndPublishedFalse(String eventId);

    List<Outbox> findByEventIdAndCorrelationIdAndMessageTypeOrderByCreatedAtDesc(
            String eventId, String correlationId, String messageType);

    List<Outbox> findByMessageTypeAndPublishedTrueAndPublishedAtBeforeOrderByPublishedAtAsc(
            String messageType, OffsetDateTime publishedAt);
}
