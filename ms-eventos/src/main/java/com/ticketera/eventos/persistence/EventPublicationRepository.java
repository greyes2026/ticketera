package com.ticketera.eventos.persistence;

import com.ticketera.eventos.domain.EventPublication;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EventPublicationRepository extends JpaRepository<EventPublication, UUID> {
    Optional<EventPublication> findByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);

    Optional<EventPublication> findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber(
            String eventId, Integer configurationVersion, String attemptId, Integer retryNumber);

    List<EventPublication> findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(
            String eventId, Integer configurationVersion);

    List<EventPublication> findByStatusAndRetryNumberLessThanEqualOrderByCreatedAtAsc(
            String status, Integer retryNumber);

    List<EventPublication> findByEventIdAndConfigurationVersionAndAttemptIdOrderByRetryNumberDesc(
        String eventId, Integer configurationVersion, String attemptId);
}
