package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.InitializationHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface InitializationHistoryRepository extends JpaRepository<InitializationHistory, UUID> {
    Optional<InitializationHistory> findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber(
            String eventId, Integer configurationVersion, String attemptId, Integer retryNumber);

    Optional<InitializationHistory> findFirstByEventIdAndConfigurationVersionAndStatusOrderByCreatedAtDesc(
            String eventId, Integer configurationVersion, String status);

    @Query("SELECT h FROM InitializationHistory h WHERE h.eventId = :eventId AND h.configurationVersion = :configurationVersion ORDER BY h.createdAt DESC")
    List<InitializationHistory> findByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);
}
