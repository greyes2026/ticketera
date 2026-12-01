package com.ticketera.eventos.service;

import com.ticketera.eventos.domain.Outbox;
import com.ticketera.eventos.persistence.OutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class OutboxDeliveryService {

    private final OutboxRepository outboxRepository;

    public OutboxDeliveryService(OutboxRepository outboxRepository) {
        this.outboxRepository = outboxRepository;
    }

    @Transactional(readOnly = true)
    public List<Outbox> findPending() {
        return outboxRepository.findByPublishedFalseOrderByCreatedAt();
    }

    @Transactional
    public void markPublished(UUID id) {
        Outbox outbox = outboxRepository.findById(id)
                .orElseThrow(() -> new IllegalStateException("No se encontró el mensaje de outbox enviado."));
        if (!Boolean.TRUE.equals(outbox.getPublished())) {
            outbox.setPublished(true);
            outbox.setPublishedAt(OffsetDateTime.now());
            outboxRepository.save(outbox);
        }
    }
}
