package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.NumberedSeat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface NumberedSeatRepository extends JpaRepository<NumberedSeat, UUID> {
    void deleteByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);

    Optional<NumberedSeat> findByEventIdAndConfigurationVersionAndZoneCodeAndSeatNumber(
            String eventId, Integer configurationVersion, String zoneCode, Integer seatNumber);

    @Modifying
    @Query("UPDATE NumberedSeat ns SET ns.available = false " +
           "WHERE ns.eventId = :eventId AND ns.configurationVersion = :configurationVersion " +
           "AND ns.zoneCode = :zoneCode AND ns.seatNumber = :seatNumber AND ns.available = true")
    int reserveSeat(@Param("eventId") String eventId,
                    @Param("configurationVersion") Integer configurationVersion,
                    @Param("zoneCode") String zoneCode,
                    @Param("seatNumber") Integer seatNumber);
}
