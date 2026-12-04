package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.InventoryZone;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface InventoryZoneRepository extends JpaRepository<InventoryZone, UUID> {
    List<InventoryZone> findByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);

    void deleteByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);
}
