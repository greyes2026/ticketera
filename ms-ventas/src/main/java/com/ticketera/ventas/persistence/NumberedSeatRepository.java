package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.NumberedSeat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface NumberedSeatRepository extends JpaRepository<NumberedSeat, UUID> {
    void deleteByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);
}
