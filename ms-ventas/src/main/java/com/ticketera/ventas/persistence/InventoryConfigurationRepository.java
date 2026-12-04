package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.InventoryConfiguration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface InventoryConfigurationRepository extends JpaRepository<InventoryConfiguration, UUID> {
    Optional<InventoryConfiguration> findByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);

    @Query("SELECT MAX(ic.configurationVersion) FROM InventoryConfiguration ic WHERE ic.eventId = :eventId")
    Optional<Integer> findMaxConfigurationVersionByEventId(@Param("eventId") String eventId);
}
