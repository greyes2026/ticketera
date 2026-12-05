package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.InventoryZone;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface InventoryZoneRepository extends JpaRepository<InventoryZone, UUID> {
    List<InventoryZone> findByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);

    void deleteByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);

    Optional<InventoryZone> findByEventIdAndConfigurationVersionAndZoneId(String eventId, Integer configurationVersion, String zoneId);

    @Modifying
    @Query("UPDATE InventoryZone iz SET iz.availableCapacity = iz.availableCapacity - :quantity " +
           "WHERE iz.eventId = :eventId AND iz.configurationVersion = :configurationVersion " +
           "AND iz.zoneId = :zoneId AND iz.availableCapacity >= :quantity")
    int decreaseCapacity(@Param("eventId") String eventId,
                        @Param("configurationVersion") Integer configurationVersion,
                        @Param("zoneId") String zoneId,
                        @Param("quantity") Integer quantity);
}
