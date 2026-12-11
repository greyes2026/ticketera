package com.ticketera.ventas.service;

import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.dto.SalesCloseResponse;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import com.ticketera.ventas.persistence.PurchaseRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class SalesCloseService {

    private final InventoryConfigurationRepository inventoryConfigRepository;
    private final PurchaseRepository purchaseRepository;

    public SalesCloseService(InventoryConfigurationRepository inventoryConfigRepository,
                            PurchaseRepository purchaseRepository) {
        this.inventoryConfigRepository = inventoryConfigRepository;
        this.purchaseRepository = purchaseRepository;
    }

    /**
     * Close sales for an event configuration version.
     * Uses PESSIMISTIC_WRITE lock on InventoryConfiguration for coordination with purchases.
     * Returns 200 CLOSED if sales are closed (whether by this call or previously).
     * Rejects with 409 EVENT_HAS_SALES if purchases exist for this event and version.
     * Coordinates with Purchase: if purchase confirms first, close is rejected.
     */
    public SalesCloseResponse closeSales(String eventId, Integer configurationVersion) {
        // Acquire pessimistic write lock on InventoryConfiguration for coordination
        InventoryConfiguration inventory = inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(eventId, configurationVersion)
                .orElseThrow(() -> new SalesCloseException("CONFIGURATION_VERSION_MISMATCH",
                        "La versión solicitada no es la versión operativa."));

        // Con el bloqueo ya tomado, solo la versión operativa (máxima) puede cerrarse,
        // aunque una versión anterior ya figure como cerrada
        Integer operativeVersion = inventoryConfigRepository
                .findMaxConfigurationVersionByEventId(eventId)
                .orElse(null);
        if (!configurationVersion.equals(operativeVersion)) {
            throw new SalesCloseException("CONFIGURATION_VERSION_MISMATCH",
                    "La versión solicitada no es la versión operativa.");
        }

        // If already closed, return success (idempotent, do not reopen)
        if (inventory.getClosed()) {
            return new SalesCloseResponse(eventId, configurationVersion, "CLOSED");
        }

        // Check for existing sales: if any purchase exists for this event and version, reject
        boolean hasSales = purchaseRepository.existsByEventIdAndConfigurationVersion(eventId, configurationVersion);
        if (hasSales) {
            throw new SalesCloseException("EVENT_HAS_SALES",
                    "El evento tiene ventas registradas.");
        }

        // Close the sales
        inventory.setClosed(true);
        inventoryConfigRepository.save(inventory);

        return new SalesCloseResponse(eventId, configurationVersion, "CLOSED");
    }

    public static class SalesCloseException extends RuntimeException {
        private final String code;

        public SalesCloseException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String getCode() {
            return code;
        }
    }
}
