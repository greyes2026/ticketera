package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.IdempotencyKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, UUID> {
    Optional<IdempotencyKey> findByClientIdAndKey(String clientId, String key);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            delete from IdempotencyKey reservation
            where reservation.id = :reservationId
              and reservation.clientId = :clientId
              and reservation.key = :idempotencyKey
              and reservation.responseStatus = 'PROCESSING'
            """)
    int deleteProcessingReservation(
            @Param("reservationId") UUID reservationId,
            @Param("clientId") String clientId,
            @Param("idempotencyKey") String idempotencyKey);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            delete from IdempotencyKey reservation
            where reservation.responseStatus = 'PROCESSING'
            """)
    int deleteAllProcessingReservations();
}
