package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.Purchase;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface PurchaseRepository extends JpaRepository<Purchase, UUID> {
    Optional<Purchase> findByPurchaseId(String purchaseId);
    Page<Purchase> findByClientIdOrderByPurchasedAtDesc(String clientId, Pageable pageable);
    boolean existsByEventIdAndConfigurationVersion(String eventId, Integer configurationVersion);
}
