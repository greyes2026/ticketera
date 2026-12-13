package com.ticketera.ventas.service;

import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.dto.SalesCloseResponse;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import com.ticketera.ventas.persistence.PurchaseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SalesCloseServiceTest {

    private static final String EVENT_ID = "evt-001";

    @Mock
    private InventoryConfigurationRepository inventoryConfigurationRepository;
    @Mock
    private PurchaseRepository purchaseRepository;

    private SalesCloseService service;

    @BeforeEach
    void setUp() {
        service = new SalesCloseService(inventoryConfigurationRepository, purchaseRepository);
    }

    @Test
    void cierraLaVersionOperativaAbierta() {
        InventoryConfiguration inventory = operative(2, false);
        when(purchaseRepository.existsByEventIdAndConfigurationVersion(EVENT_ID, 2)).thenReturn(false);

        SalesCloseResponse response = service.closeSales(EVENT_ID, 2);

        assertEquals("CLOSED", response.getStatus());
        assertTrue(inventory.getClosed());
        verify(inventoryConfigurationRepository).save(inventory);
    }

    @Test
    void repetirCierreDeLaVersionOperativaCerradaEsIdempotente() {
        operative(2, true);

        SalesCloseResponse response = service.closeSales(EVENT_ID, 2);

        assertEquals("CLOSED", response.getStatus());
        verify(inventoryConfigurationRepository, never()).save(any());
        verifyNoInteractions(purchaseRepository);
    }

    @Test
    void versionAnteriorRespondeMismatchAunqueEsteCerrada() {
        InventoryConfiguration previous = new InventoryConfiguration();
        previous.setClosed(true);
        when(inventoryConfigurationRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1))
                .thenReturn(Optional.of(previous));
        when(inventoryConfigurationRepository.findMaxConfigurationVersionByEventId(EVENT_ID))
                .thenReturn(Optional.of(2));

        SalesCloseService.SalesCloseException exception = assertThrows(
                SalesCloseService.SalesCloseException.class, () -> service.closeSales(EVENT_ID, 1));

        assertEquals("CONFIGURATION_VERSION_MISMATCH", exception.getCode());
        InOrder order = inOrder(inventoryConfigurationRepository);
        order.verify(inventoryConfigurationRepository)
                .findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1);
        order.verify(inventoryConfigurationRepository).findMaxConfigurationVersionByEventId(EVENT_ID);
        verify(inventoryConfigurationRepository, never()).save(any());
        verifyNoInteractions(purchaseRepository);
    }

    @Test
    void versionInexistenteRespondeMismatch() {
        when(inventoryConfigurationRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 3))
                .thenReturn(Optional.empty());

        assertEquals("CONFIGURATION_VERSION_MISMATCH", assertThrows(
                SalesCloseService.SalesCloseException.class,
                () -> service.closeSales(EVENT_ID, 3)).getCode());
    }

    @Test
    void eventoSinInventarioMantieneMismatch() {
        when(inventoryConfigurationRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1))
                .thenReturn(Optional.empty());

        assertEquals("CONFIGURATION_VERSION_MISMATCH", assertThrows(
                SalesCloseService.SalesCloseException.class,
                () -> service.closeSales(EVENT_ID, 1)).getCode());
    }

    @Test
    void ventasExistentesImpidenElCierreDeLaVersionOperativa() {
        InventoryConfiguration inventory = operative(2, false);
        when(purchaseRepository.existsByEventIdAndConfigurationVersion(EVENT_ID, 2)).thenReturn(true);

        assertEquals("EVENT_HAS_SALES", assertThrows(
                SalesCloseService.SalesCloseException.class,
                () -> service.closeSales(EVENT_ID, 2)).getCode());
        assertFalse(inventory.getClosed());
        verify(inventoryConfigurationRepository, never()).save(any());
    }

    private InventoryConfiguration operative(int version, boolean closed) {
        InventoryConfiguration inventory = new InventoryConfiguration();
        inventory.setClosed(closed);
        when(inventoryConfigurationRepository.findMaxConfigurationVersionByEventId(EVENT_ID))
                .thenReturn(Optional.of(version));
        when(inventoryConfigurationRepository
                .findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, version))
                .thenReturn(Optional.of(inventory));
        return inventory;
    }
}
