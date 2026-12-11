package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.domain.IdempotencyKey;
import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.dto.ErrorResponse;
import com.ticketera.ventas.dto.PurchaseRequest;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import com.ticketera.ventas.persistence.InventoryZoneRepository;
import com.ticketera.ventas.persistence.NumberedSeatRepository;
import com.ticketera.ventas.persistence.PurchaseRepository;
import com.ticketera.ventas.persistence.TicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PurchaseServiceTest {

    private static final String CLIENT_ID = "client-001";
    private static final String IDEMPOTENCY_KEY = "purchase-key-001";
    private static final String EVENT_ID = "evt-001";
    private static final String REQUEST_JSON =
            "{\"eventId\":\"evt-001\",\"configurationVersion\":1,\"seats\":[],\"zones\":[{\"zoneId\":\"GENERAL\",\"quantity\":1}]}";

    @Mock
    private PurchaseRepository purchaseRepository;
    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private InventoryConfigurationRepository inventoryConfigurationRepository;
    @Mock
    private InventoryZoneRepository inventoryZoneRepository;
    @Mock
    private NumberedSeatRepository numberedSeatRepository;
    @Mock
    private IdempotencyService idempotencyService;
    @Mock
    private SalesInitializationState initializationState;
    @Mock
    private EventExistenceVerificationService eventExistenceVerificationService;
    @Mock
    private PlatformTransactionManager transactionManager;

    private PurchaseService purchaseService;
    private PurchaseRequest request;

    @BeforeEach
    void setUp() {
        request = new PurchaseRequest();
        request.setEventId(EVENT_ID);
        request.setConfigurationVersion(1);
        PurchaseRequest.ZoneQuantityRequest zone = new PurchaseRequest.ZoneQuantityRequest();
        zone.setZoneId("GENERAL");
        zone.setQuantity(1);
        request.setZones(java.util.List.of(zone));
        request.setSeats(java.util.List.of());

        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        purchaseService = new PurchaseService(
                purchaseRepository,
                ticketRepository,
                inventoryConfigurationRepository,
                inventoryZoneRepository,
                numberedSeatRepository,
                idempotencyService,
                initializationState,
                eventExistenceVerificationService,
                new ObjectMapper(),
                transactionTemplate,
                "");

        when(initializationState.isReady()).thenReturn(true);
        lenient().when(idempotencyService.toJson(request)).thenReturn(REQUEST_JSON);
    }

    @Test
    void compraSeRechazaCuandoElServicioTodaviaNoEstaInicializado() {
        when(initializationState.isReady()).thenReturn(false);

        PurchaseService.PurchaseException exception = assertThrows(
                PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(
                        CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"));

        assertEquals("SERVICE_UNAVAILABLE", exception.getCode());

        verify(initializationState).isReady();
        verifyNoInteractions(
                idempotencyService,
                transactionManager,
                purchaseRepository,
                ticketRepository,
                inventoryConfigurationRepository,
                inventoryZoneRepository,
                numberedSeatRepository,
                eventExistenceVerificationService
        );
    }

    @Test
    void compraSinInventarioYEventoInexistentePersiste404Funcional() {
        stubPurchaseTransaction();
        UUID reservationId = UUID.randomUUID();
        when(idempotencyService.reserveProcessing(
                CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"))
                .thenReturn(Optional.of(reservationId));
        when(eventExistenceVerificationService.verifyEventExists(EVENT_ID))
                .thenReturn(new EventExistenceVerificationService.EventExistence(false, null));

        PurchaseService.PurchaseException exception = assertThrows(
                PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(
                        CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"));

        assertEquals("EVENT_NOT_FOUND", exception.getCode());
        verify(idempotencyService).storeError(
                CLIENT_ID, IDEMPOTENCY_KEY, "EVENT_NOT_FOUND", "Evento no encontrado.");
        verify(idempotencyService, never()).releaseProcessing(any(), any(), any());
    }

    @Test
    void compraSinInventarioYEventoExistentePersiste409Funcional() {
        stubPurchaseTransaction();
        UUID reservationId = UUID.randomUUID();
        when(idempotencyService.reserveProcessing(
                CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"))
                .thenReturn(Optional.of(reservationId));
        when(eventExistenceVerificationService.verifyEventExists(EVENT_ID))
                .thenReturn(new EventExistenceVerificationService.EventExistence(
                        true, java.util.Map.of("eventId", EVENT_ID, "exists", true)));

        PurchaseService.PurchaseException exception = assertThrows(
                PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(
                        CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"));

        assertEquals("SALE_NOT_OPEN", exception.getCode());
        verify(idempotencyService).storeError(
                CLIENT_ID, IDEMPOTENCY_KEY, "SALE_NOT_OPEN",
                "Las ventas del evento no están abiertas.");
        verify(idempotencyService, never()).releaseProcessing(any(), any(), any());
    }

    @Test
    void falloTecnicoLiberaLaReservaYNoLoPersisteComoResultadoTerminal() {
        stubPurchaseTransaction();
        UUID reservationId = UUID.randomUUID();
        when(idempotencyService.reserveProcessing(
                CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"))
                .thenReturn(Optional.of(reservationId));
        when(eventExistenceVerificationService.verifyEventExists(EVENT_ID))
                .thenThrow(new EventExistenceVerificationService.EventExistenceVerificationException(
                        "SERVICE_UNAVAILABLE", "No se pudo verificar la existencia del evento."));
        when(idempotencyService.releaseProcessing(reservationId, CLIENT_ID, IDEMPOTENCY_KEY))
                .thenReturn(true);

        PurchaseService.PurchaseException exception = assertThrows(
                PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(
                        CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"));

        assertEquals("SERVICE_UNAVAILABLE", exception.getCode());
        InOrder order = inOrder(transactionManager, idempotencyService);
        order.verify(transactionManager).rollback(any(TransactionStatus.class));
        order.verify(idempotencyService).releaseProcessing(
                reservationId, CLIENT_ID, IDEMPOTENCY_KEY);
        verify(idempotencyService, never()).storeError(
                CLIENT_ID, IDEMPOTENCY_KEY, "SERVICE_UNAVAILABLE", exception.getMessage());
    }

    @Test
    void mismaClavePuedeReintentarDespuesDelFalloTecnico() {
        stubPurchaseTransaction();
        UUID firstReservationId = UUID.randomUUID();
        UUID secondReservationId = UUID.randomUUID();
        when(idempotencyService.reserveProcessing(
                eq(CLIENT_ID), eq(IDEMPOTENCY_KEY), eq(request), any()))
                .thenReturn(Optional.of(firstReservationId), Optional.of(secondReservationId));
        when(eventExistenceVerificationService.verifyEventExists(EVENT_ID))
                .thenThrow(new EventExistenceVerificationService.EventExistenceVerificationException(
                        "SERVICE_UNAVAILABLE", "No se pudo verificar la existencia del evento."))
                .thenReturn(new EventExistenceVerificationService.EventExistence(
                        true, java.util.Map.of("eventId", EVENT_ID, "exists", true)));
        when(idempotencyService.releaseProcessing(firstReservationId, CLIENT_ID, IDEMPOTENCY_KEY))
                .thenReturn(true);

        assertEquals("SERVICE_UNAVAILABLE", assertThrows(
                PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(
                        CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1")).getCode());
        assertEquals("SALE_NOT_OPEN", assertThrows(
                PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(
                        CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-2")).getCode());

        verify(eventExistenceVerificationService, times(2)).verifyEventExists(EVENT_ID);
        verify(idempotencyService, times(2)).reserveProcessing(
                eq(CLIENT_ID), eq(IDEMPOTENCY_KEY), eq(request), any());
        verify(idempotencyService).releaseProcessing(
                firstReservationId, CLIENT_ID, IDEMPOTENCY_KEY);
        verify(idempotencyService).storeError(
                CLIENT_ID, IDEMPOTENCY_KEY, "SALE_NOT_OPEN",
                "Las ventas del evento no están abiertas.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"EVENT_NOT_FOUND", "SALE_NOT_OPEN"})
    void reproduceRechazoFuncionalSinConsultarEventos(String code) throws Exception {
        IdempotencyKey existing = new IdempotencyKey();
        existing.setClientId(CLIENT_ID);
        existing.setKey(IDEMPOTENCY_KEY);
        existing.setRequestContent(REQUEST_JSON);
        existing.setResponseStatus(code);
        existing.setResponseContent(new ObjectMapper().writeValueAsString(
                new ErrorResponse(code, "rechazo almacenado", "")));
        when(idempotencyService.checkExisting(CLIENT_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existing));

        PurchaseService.PurchaseException exception = assertThrows(
                PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(
                        CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-2"));

        assertEquals(code, exception.getCode());
        assertEquals("rechazo almacenado", exception.getMessage());
        verify(eventExistenceVerificationService, never()).verifyEventExists(any());
        verify(idempotencyService, never()).reserveProcessing(any(), any(), any(), any());
    }

    @Test
    void versionLocalNoVigenteNoConsultaExistenciaRemota() {
        stubTransactionManager();
        UUID reservationId = UUID.randomUUID();
        when(idempotencyService.reserveProcessing(
                CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"))
                .thenReturn(Optional.of(reservationId));
        when(inventoryConfigurationRepository.findMaxConfigurationVersionByEventId(EVENT_ID))
                .thenReturn(Optional.of(2));

        PurchaseService.PurchaseException exception = assertThrows(
                PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(
                        CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"));

        assertEquals("CONFIGURATION_VERSION_MISMATCH", exception.getCode());
        verify(eventExistenceVerificationService, never()).verifyEventExists(any());
    }

    @Test
    void versionQueDejaDeSerMaximaTrasElBloqueoSeRechaza() {
        stubTransactionManager();
        when(idempotencyService.reserveProcessing(CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"))
                .thenReturn(Optional.of(UUID.randomUUID()));
        when(inventoryConfigurationRepository.findMaxConfigurationVersionByEventId(EVENT_ID))
                .thenReturn(Optional.of(1), Optional.of(2));
        InventoryConfiguration inventory = new InventoryConfiguration();
        inventory.setSalesEnabled(true);
        inventory.setClosed(false);
        inventory.setStartsAt(OffsetDateTime.now().plusHours(1));
        when(inventoryConfigurationRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1))
                .thenReturn(Optional.of(inventory));

        PurchaseService.PurchaseException exception = assertThrows(PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"));

        assertEquals("CONFIGURATION_VERSION_MISMATCH", exception.getCode());
        InOrder order = inOrder(inventoryConfigurationRepository);
        order.verify(inventoryConfigurationRepository).findMaxConfigurationVersionByEventId(EVENT_ID);
        order.verify(inventoryConfigurationRepository).findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1);
        order.verify(inventoryConfigurationRepository).findMaxConfigurationVersionByEventId(EVENT_ID);
        verifyNoInteractions(purchaseRepository, ticketRepository);
    }

    @Test
    void inicioFuturoPermiteContinuarLaCompra() {
        PurchaseService.PurchaseException exception = purchaseWithStartsAt(
                OffsetDateTime.now().plusHours(1));

        // El flujo supera la regla temporal y se detiene luego en disponibilidad (zona no stubbeada)
        assertEquals("INVENTORY_UNAVAILABLE", exception.getCode());
    }

    @Test
    void inicioPasadoRechazaLaCompraConSaleNotOpen() {
        PurchaseService.PurchaseException exception = purchaseWithStartsAt(
                OffsetDateTime.now().minusHours(1));

        assertEquals("SALE_NOT_OPEN", exception.getCode());
        verify(idempotencyService).storeError(
                CLIENT_ID, IDEMPOTENCY_KEY, "SALE_NOT_OPEN",
                "Las ventas del evento no están abiertas.");
    }

    @Test
    void inicioNuloFalloTecnicoLiberaLaReserva() {
        PurchaseService.PurchaseException exception = purchaseWithStartsAt(null);

        assertEquals("SERVICE_UNAVAILABLE", exception.getCode());
        verify(idempotencyService).releaseProcessing(any(), eq(CLIENT_ID), eq(IDEMPOTENCY_KEY));
        verify(idempotencyService, never()).storeError(any(), any(), any(), any());
    }

    private PurchaseService.PurchaseException purchaseWithStartsAt(OffsetDateTime startsAt) {
        stubTransactionManager();
        when(idempotencyService.reserveProcessing(CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"))
                .thenReturn(Optional.of(UUID.randomUUID()));
        when(inventoryConfigurationRepository.findMaxConfigurationVersionByEventId(EVENT_ID))
                .thenReturn(Optional.of(1));
        InventoryConfiguration inventory = new InventoryConfiguration();
        inventory.setSalesEnabled(true);
        inventory.setClosed(false);
        inventory.setStartsAt(startsAt);
        when(inventoryConfigurationRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1))
                .thenReturn(Optional.of(inventory));
        return assertThrows(PurchaseService.PurchaseException.class,
                () -> purchaseService.processPurchase(CLIENT_ID, IDEMPOTENCY_KEY, request, "corr-1"));
    }

    private void stubPurchaseTransaction() {
        stubTransactionManager();
        when(inventoryConfigurationRepository.findMaxConfigurationVersionByEventId(EVENT_ID))
                .thenReturn(Optional.empty());
    }

    private void stubTransactionManager() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(invocation -> new SimpleTransactionStatus());
    }
}
