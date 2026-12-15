package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.Purchase;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PurchaseRepository extends JpaRepository<Purchase, UUID> {
    Optional<Purchase> findByPurchaseId(String purchaseId);
    Page<Purchase> findByClientIdOrderByPurchasedAtDesc(String clientId, Pageable pageable);

    @Query("select p.eventId as eventId, p.purchasedAt as purchasedAt from Purchase p "
            + "where p.clientId = :clientId order by p.purchasedAt desc")
    Slice<PurchasedEvent> findPurchasedEvents(@Param("clientId") String clientId, Pageable pageable);

    boolean existsByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);

    interface PurchasedEvent {
        String getEventId();
        OffsetDateTime getPurchasedAt();
    }
}
