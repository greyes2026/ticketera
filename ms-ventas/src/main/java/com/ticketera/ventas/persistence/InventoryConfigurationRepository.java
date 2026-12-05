package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.InventoryConfiguration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface InventoryConfigurationRepository extends JpaRepository<InventoryConfiguration, UUID> {
    Optional<InventoryConfiguration> findByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);

    @Query("SELECT MAX(ic.configurationVersion) FROM InventoryConfiguration ic WHERE ic.eventId = :eventId")
    Optional<Integer> findMaxConfigurationVersionByEventId(@Param("eventId") String eventId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT ic FROM InventoryConfiguration ic WHERE ic.eventId = :eventId AND ic.configurationVersion = :configurationVersion")
    Optional<InventoryConfiguration> findByEventIdAndConfigurationVersionForUpdate(@Param("eventId") String eventId,
                                                                                   @Param("configurationVersion") Integer configurationVersion);
}
