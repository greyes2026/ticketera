package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.domain.IdempotencyKey;
import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.domain.InventoryZone;
import com.ticketera.ventas.domain.NumberedSeat;
import com.ticketera.ventas.domain.Purchase;
import com.ticketera.ventas.domain.Ticket;
import com.ticketera.ventas.dto.ErrorResponse;
import com.ticketera.ventas.dto.ErrorResponseWithDetails;
import com.ticketera.ventas.dto.InventoryUnavailableDetails;
import com.ticketera.ventas.dto.PurchaseRequest;
import com.ticketera.ventas.dto.PurchaseResponse;
import com.ticketera.ventas.persistence.InventoryConfigurationRepository;
import com.ticketera.ventas.persistence.InventoryZoneRepository;
import com.ticketera.ventas.persistence.NumberedSeatRepository;
import com.ticketera.ventas.persistence.PurchaseRepository;
import com.ticketera.ventas.persistence.TicketRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class PurchaseService {

    private final PurchaseRepository purchaseRepository;
    private final TicketRepository ticketRepository;
    private final InventoryConfigurationRepository inventoryConfigRepository;
    private final InventoryZoneRepository inventoryZoneRepository;
    private final NumberedSeatRepository numberedSeatRepository;
    private final IdempotencyService idempotencyService;
    private final SalesInitializationState initializationState;
    private final EventExistenceVerificationService eventExistenceVerificationService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final String paymentSimulatorRejectEventId;

    public PurchaseService(PurchaseRepository purchaseRepository,
                          TicketRepository ticketRepository,
                          InventoryConfigurationRepository inventoryConfigRepository,
                          InventoryZoneRepository inventoryZoneRepository,
                          NumberedSeatRepository numberedSeatRepository,
                          IdempotencyService idempotencyService,
                          SalesInitializationState initializationState,
                          EventExistenceVerificationService eventExistenceVerificationService,
                          ObjectMapper objectMapper,
                          TransactionTemplate transactionTemplate,
                          @Value("${ventas.payment.simulator.reject-event-id:}") String paymentSimulatorRejectEventId) {
        this.purchaseRepository = purchaseRepository;
        this.ticketRepository = ticketRepository;
        this.inventoryConfigRepository = inventoryConfigRepository;
        this.inventoryZoneRepository = inventoryZoneRepository;
        this.numberedSeatRepository = numberedSeatRepository;
        this.idempotencyService = idempotencyService;
        this.initializationState = initializationState;
        this.eventExistenceVerificationService = eventExistenceVerificationService;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.paymentSimulatorRejectEventId = paymentSimulatorRejectEventId;
    }

    public PurchaseResponse processPurchase(String clientId, String idempotencyKey,
                                        PurchaseRequest request,
                                        String correlationId) {
        if (!initializationState.isReady()) {
            throw new PurchaseException(
                "SERVICE_UNAVAILABLE",
                "El servicio de ventas todavía no está inicializado."
            );
        }
        String serializedRequest = idempotencyService.toJson(request);

        // 1. Consultar clave existente y comparar contenido antes de validar compra nueva o reservar
        Optional<IdempotencyKey> existingKey = idempotencyService.checkExisting(clientId, idempotencyKey);
        if (existingKey.isPresent()) {
            return resolveExistingKey(existingKey.get(), serializedRequest, request);
        }

        // 2. Validar estructura del request para una solicitud nueva
        validatePurchaseRequest(request);

        List<PurchaseRequest.SeatRequest> seats = request.getSeats() != null
                ? request.getSeats() : new ArrayList<>();
        List<PurchaseRequest.ZoneQuantityRequest> zones = request.getZones() != null
                ? request.getZones() : new ArrayList<>();

        // 3. Reservar PROCESSING en transacción independiente (REQUIRES_NEW)
        Optional<UUID> reservationId = idempotencyService.reserveProcessing(
                clientId, idempotencyKey, request, correlationId);
        if (reservationId.isEmpty()) {
            Optional<IdempotencyKey> retryKey = idempotencyService.checkExisting(clientId, idempotencyKey);
            if (retryKey.isPresent()) {
                return resolveExistingKey(retryKey.get(), serializedRequest, request);
            }
            throw new PurchaseException("INTERNAL_ERROR", "Error al reservar clave de idempotencia.");
        }

        // 4. Ejecutar compra dentro de la transacción de compra
        try {
            return transactionTemplate.execute(status ->
                    executePurchaseInTransaction(clientId, idempotencyKey, request, seats, zones)
            );
        } catch (PurchaseException pe) {
            // La transacción de compra ya hizo rollback al salir de transactionTemplate.execute(...)
            if ("SERVICE_UNAVAILABLE".equals(pe.getCode())) {
                boolean released = idempotencyService.releaseProcessing(
                        reservationId.get(), clientId, idempotencyKey);
                if (!released) {
                    Optional<IdempotencyKey> currentKey =
                            idempotencyService.checkExisting(clientId, idempotencyKey);
                    if (currentKey.isEmpty()) {
                        throw pe;
                    }
                    IdempotencyKey current = currentKey.get();
                    if (!reservationId.get().equals(current.getId())
                            || !"PROCESSING".equals(current.getResponseStatus())) {
                        return resolveExistingKey(current, serializedRequest, request);
                    }
                    throw new PurchaseException(
                            "INTERNAL_ERROR", "No se pudo liberar la reserva de idempotencia.");
                }
            } else {
                persistFunctionalRejection(clientId, idempotencyKey, pe, correlationId);
            }
            throw pe;
        } catch (RuntimeException ex) {
            idempotencyService.storeError(clientId, idempotencyKey, "INTERNAL_ERROR", "Error interno.");
            throw new PurchaseException("INTERNAL_ERROR", "Error interno.");
        }
    }

    private PurchaseResponse executePurchaseInTransaction(String clientId,
                                                           String idempotencyKey,
                                                           PurchaseRequest request,
                                                           List<PurchaseRequest.SeatRequest> seats,
                                                           List<PurchaseRequest.ZoneQuantityRequest> zones) {
        Integer currentMaxVersion = inventoryConfigRepository
                .findMaxConfigurationVersionByEventId(request.getEventId())
                .orElse(null);
        if (currentMaxVersion == null) {
            EventExistenceVerificationService.EventExistence existence;
            try {
                existence = eventExistenceVerificationService.verifyEventExists(request.getEventId());
            } catch (EventExistenceVerificationService.EventExistenceVerificationException e) {
                throw new PurchaseException("SERVICE_UNAVAILABLE", e.getMessage());
            }
            if (!existence.exists()) {
                throw new PurchaseException("EVENT_NOT_FOUND", "Evento no encontrado.");
            }
            throw new PurchaseException("SALE_NOT_OPEN", "Las ventas del evento no están abiertas.");
        }
        if (!currentMaxVersion.equals(request.getConfigurationVersion())) {
            throw new PurchaseException("CONFIGURATION_VERSION_MISMATCH",
                    "La versión de inventario no está vigente.");
        }

        InventoryConfiguration inventory = inventoryConfigRepository
                .findByEventIdAndConfigurationVersionForUpdate(request.getEventId(), request.getConfigurationVersion())
                .orElseThrow(() -> new PurchaseException("CONFIGURATION_VERSION_MISMATCH",
                        "La versión de inventario no está vigente."));

        // Revalidación tras el bloqueo: otra transacción pudo confirmar una versión posterior mientras esperábamos
        Integer maxVersionAfterLock = inventoryConfigRepository
                .findMaxConfigurationVersionByEventId(request.getEventId())
                .orElse(null);
        if (!request.getConfigurationVersion().equals(maxVersionAfterLock)) {
            throw new PurchaseException("CONFIGURATION_VERSION_MISMATCH",
                    "La versión de inventario no está vigente.");
        }

        if (!Boolean.TRUE.equals(inventory.getSalesEnabled()) || Boolean.TRUE.equals(inventory.getClosed())) {
            throw new PurchaseException("SALE_NOT_OPEN", "Las ventas del evento no están abiertas.");
        }

        if (inventory.getStartsAt() == null) {
            throw new PurchaseException("SERVICE_UNAVAILABLE", "No se pudo determinar el inicio del evento.");
        }
        if (!OffsetDateTime.now().isBefore(inventory.getStartsAt())) {
            throw new PurchaseException("SALE_NOT_OPEN", "Las ventas del evento no están abiertas.");
        }

        InventoryUnavailableDetails unavailable = checkInventoryAvailability(inventory, seats, zones);
        if (unavailable != null && (!unavailable.getSeats().isEmpty() || !unavailable.getZones().isEmpty())) {
            throw new PurchaseException("INVENTORY_UNAVAILABLE",
                    "Una parte de la selección no está disponible.", unavailable);
        }

        processPayment(request);

        String purchaseId = "pur-" + UUID.randomUUID().toString().substring(0, 8);
        OffsetDateTime purchasedAt = OffsetDateTime.now();
        BigDecimal totalPaid = calculateTotal(seats, zones, inventory);

        Purchase purchase = new Purchase();
        purchase.setPurchaseId(purchaseId);
        purchase.setClientId(clientId);
        purchase.setEventId(request.getEventId());
        purchase.setConfigurationVersion(request.getConfigurationVersion());
        purchase.setTotalPaid(totalPaid);
        purchase.setPurchasedAt(purchasedAt);

        Purchase savedPurchase = purchaseRepository.save(purchase);
        List<Ticket> ticketsList = new ArrayList<>();

        for (PurchaseRequest.SeatRequest seat : seats) {
            int updated = numberedSeatRepository.reserveSeat(
                    request.getEventId(),
                    request.getConfigurationVersion(),
                    seat.getZoneId(),
                    seat.getSeatNumber()
            );
            if (updated != 1) {
                InventoryUnavailableDetails seatConflict = new InventoryUnavailableDetails(
                        List.of(new InventoryUnavailableDetails.SeatConflict(seat.getZoneId(), seat.getSeatNumber())),
                        List.of()
                );
                throw new PurchaseException("INVENTORY_UNAVAILABLE",
                        "Una parte de la selección no está disponible.", seatConflict);
            }

            InventoryZone zone = inventoryZoneRepository
                    .findByEventIdAndConfigurationVersionAndZoneId(
                            request.getEventId(),
                            request.getConfigurationVersion(),
                            seat.getZoneId()
                    ).orElseThrow(() -> new PurchaseException("INVENTORY_UNAVAILABLE",
                            "Una parte de la selección no está disponible."));

            ticketsList.add(createTicket(savedPurchase, zone, seat.getSeatNumber(), request, inventory));
        }

        for (PurchaseRequest.ZoneQuantityRequest zoneQty : zones) {
            int updated = inventoryZoneRepository.decreaseCapacity(
                    request.getEventId(),
                    request.getConfigurationVersion(),
                    zoneQty.getZoneId(),
                    zoneQty.getQuantity()
            );
            if (updated != 1) {
                int available = inventoryZoneRepository
                        .findByEventIdAndConfigurationVersionAndZoneId(
                                request.getEventId(),
                                request.getConfigurationVersion(),
                                zoneQty.getZoneId()
                        )
                        .map(InventoryZone::getAvailableCapacity)
                        .orElse(0);

                InventoryUnavailableDetails zoneConflict = new InventoryUnavailableDetails(
                        List.of(),
                        List.of(new InventoryUnavailableDetails.ZoneConflict(
                                zoneQty.getZoneId(),
                                zoneQty.getQuantity(),
                                available
                        ))
                );
                throw new PurchaseException("INVENTORY_UNAVAILABLE",
                        "Una parte de la selección no está disponible.", zoneConflict);
            }

            InventoryZone zone = inventoryZoneRepository
                    .findByEventIdAndConfigurationVersionAndZoneId(
                            request.getEventId(),
                            request.getConfigurationVersion(),
                            zoneQty.getZoneId()
                    ).orElseThrow(() -> new PurchaseException("INVENTORY_UNAVAILABLE",
                            "Una parte de la selección no está disponible."));

            for (int i = 0; i < zoneQty.getQuantity(); i++) {
                ticketsList.add(createTicket(savedPurchase, zone, null, request, inventory));
            }
        }

        savedPurchase.setTickets(new HashSet<>(ticketsList));
        purchaseRepository.save(savedPurchase);

        List<PurchaseResponse.TicketResponse> ticketResponses = ticketsList.stream()
                .map(this::convertToTicketResponse)
                .collect(Collectors.toList());

        PurchaseResponse response = new PurchaseResponse(
                savedPurchase.getPurchaseId(),
                savedPurchase.getPurchasedAt().toString(),
                savedPurchase.getTotalPaid().toPlainString(),
                ticketResponses
        );

        idempotencyService.storeSuccessInCurrentTransaction(clientId, idempotencyKey, response);

        return response;
    }

    private void persistFunctionalRejection(String clientId, String idempotencyKey,
                                            PurchaseException pe, String correlationId) {
        if ("INVENTORY_UNAVAILABLE".equals(pe.getCode()) && pe.getDetails() != null) {
            ErrorResponseWithDetails errorWithDetails = new ErrorResponseWithDetails(
                    pe.getCode(),
                    pe.getMessage(),
                    correlationId != null ? correlationId : "",
                    pe.getDetails()
            );
            idempotencyService.storeErrorWithDetails(
                    clientId,
                    idempotencyKey,
                    pe.getCode(),
                    pe.getMessage(),
                    errorWithDetails
            );
            return;
        }

        idempotencyService.storeError(clientId, idempotencyKey, pe.getCode(), pe.getMessage());
    }

    private PurchaseResponse resolveExistingKey(IdempotencyKey key, String serializedRequest,
                                                PurchaseRequest request) {
        if (!serializedRequest.equals(key.getRequestContent())) {
            throw new PurchaseException("IDEMPOTENCY_KEY_REUSED",
                    "La clave de idempotencia ya fue utilizada con otro contenido.");
        }

        if ("PROCESSING".equals(key.getResponseStatus())) {
            return null;
        }

        return handleIdempotentResponse(key, request);
    }

    private void validatePurchaseRequest(PurchaseRequest request) {
        if (request == null) {
            throw new PurchaseException("INVALID_REQUEST", "Solicitud inválida.");
        }
        if (request.getEventId() == null || request.getEventId().isEmpty()) {
            throw new PurchaseException("INVALID_REQUEST", "Solicitud inválida.");
        }
        if (request.getConfigurationVersion() == null || request.getConfigurationVersion() <= 0) {
            throw new PurchaseException("INVALID_REQUEST", "Solicitud inválida.");
        }

        List<PurchaseRequest.SeatRequest> seats = request.getSeats() != null
                ? request.getSeats() : new ArrayList<>();
        List<PurchaseRequest.ZoneQuantityRequest> zones = request.getZones() != null
                ? request.getZones() : new ArrayList<>();

        if (seats.isEmpty() && zones.isEmpty()) {
            throw new PurchaseException("INVALID_REQUEST", "Solicitud inválida.");
        }

        Set<String> seatKeys = new HashSet<>();
        for (PurchaseRequest.SeatRequest seat : seats) {
            if (seat.getZoneId() == null || seat.getZoneId().isEmpty()
                    || seat.getSeatNumber() == null || seat.getSeatNumber() <= 0) {
                throw new PurchaseException("INVALID_REQUEST", "Solicitud inválida.");
            }
            String key = seat.getZoneId() + ":" + seat.getSeatNumber();
            if (!seatKeys.add(key)) {
                throw new PurchaseException("INVALID_REQUEST", "Solicitud inválida.");
            }
        }

        Set<String> zoneKeys = new HashSet<>();
        for (PurchaseRequest.ZoneQuantityRequest zone : zones) {
            if (zone.getZoneId() == null || zone.getZoneId().isEmpty()
                    || zone.getQuantity() == null || zone.getQuantity() <= 0) {
                throw new PurchaseException("INVALID_REQUEST", "Solicitud inválida.");
            }
            if (!zoneKeys.add(zone.getZoneId())) {
                throw new PurchaseException("INVALID_REQUEST", "Solicitud inválida.");
            }
        }
    }

    private InventoryUnavailableDetails checkInventoryAvailability(InventoryConfiguration inventory,
                                                                   List<PurchaseRequest.SeatRequest> seats,
                                                                   List<PurchaseRequest.ZoneQuantityRequest> zones) {
        List<InventoryUnavailableDetails.SeatConflict> seatConflicts = new ArrayList<>();
        List<InventoryUnavailableDetails.ZoneConflict> zoneConflicts = new ArrayList<>();

        for (PurchaseRequest.SeatRequest seat : seats) {
            Optional<NumberedSeat> numberedSeat = numberedSeatRepository
                    .findByEventIdAndConfigurationVersionAndZoneCodeAndSeatNumber(
                            inventory.getEventId(),
                            inventory.getConfigurationVersion(),
                            seat.getZoneId(),
                            seat.getSeatNumber()
                    );

            if (numberedSeat.isEmpty() || !Boolean.TRUE.equals(numberedSeat.get().getAvailable())) {
                seatConflicts.add(new InventoryUnavailableDetails.SeatConflict(
                        seat.getZoneId(), seat.getSeatNumber()));
            }
        }

        for (PurchaseRequest.ZoneQuantityRequest zone : zones) {
            Optional<InventoryZone> inventoryZone = inventoryZoneRepository
                    .findByEventIdAndConfigurationVersionAndZoneId(
                            inventory.getEventId(),
                            inventory.getConfigurationVersion(),
                            zone.getZoneId()
                    );

            if (inventoryZone.isEmpty() || inventoryZone.get().getAvailableCapacity() < zone.getQuantity()) {
                int available = inventoryZone.map(InventoryZone::getAvailableCapacity).orElse(0);
                zoneConflicts.add(new InventoryUnavailableDetails.ZoneConflict(
                        zone.getZoneId(),
                        zone.getQuantity(),
                        available
                ));
            }
        }

        if (!seatConflicts.isEmpty() || !zoneConflicts.isEmpty()) {
            return new InventoryUnavailableDetails(seatConflicts, zoneConflicts);
        }

        return null;
    }

    private void processPayment(PurchaseRequest request) {
        // MVP payment simulator: check if configured reject event ID matches the request event ID
        if (paymentSimulatorRejectEventId != null
            && !paymentSimulatorRejectEventId.trim().isEmpty()) {
            String configuredRejectEventId = paymentSimulatorRejectEventId.trim();
            if (configuredRejectEventId.equals(request.getEventId())) {
                throw new PurchaseException("PAYMENT_REJECTED", "El pago fue rechazado.");
            }
        }
        // For all other events, or when simulator is not configured, payment is approved implicitly
    }

    private Ticket createTicket(Purchase purchase, InventoryZone zone, Integer seatNumber,
                                PurchaseRequest request, InventoryConfiguration inventory) {
        Ticket ticket = new Ticket();
        ticket.setTicketId("tkt-" + UUID.randomUUID().toString().substring(0, 8));
        ticket.setPurchase(purchase);
        ticket.setEventId(request.getEventId());
        ticket.setConfigurationVersion(request.getConfigurationVersion());
        ticket.setZoneId(zone.getZoneId());
        ticket.setSeatNumber(seatNumber);
        ticket.setEventName(inventory.getEventName() != null ? inventory.getEventName() : "");
        ticket.setEventDateTime(inventory.getStartsAt() != null ? inventory.getStartsAt() : OffsetDateTime.now());
        ticket.setLocation(inventory.getLocation() != null ? inventory.getLocation() : "");
        ticket.setPricePaid(zone.getPriceARS());

        return ticketRepository.save(ticket);
    }

    private BigDecimal calculateTotal(List<PurchaseRequest.SeatRequest> seats,
                                      List<PurchaseRequest.ZoneQuantityRequest> zones,
                                      InventoryConfiguration inventory) {
        BigDecimal total = BigDecimal.ZERO;

        for (PurchaseRequest.SeatRequest seat : seats) {
            Optional<InventoryZone> zone = inventoryZoneRepository
                    .findByEventIdAndConfigurationVersionAndZoneId(
                            inventory.getEventId(),
                            inventory.getConfigurationVersion(),
                            seat.getZoneId()
                    );
            if (zone.isPresent()) {
                total = total.add(zone.get().getPriceARS());
            }
        }

        for (PurchaseRequest.ZoneQuantityRequest zone : zones) {
            Optional<InventoryZone> inventoryZone = inventoryZoneRepository
                    .findByEventIdAndConfigurationVersionAndZoneId(
                            inventory.getEventId(),
                            inventory.getConfigurationVersion(),
                            zone.getZoneId()
                    );
            if (inventoryZone.isPresent()) {
                total = total.add(inventoryZone.get().getPriceARS()
                        .multiply(new BigDecimal(zone.getQuantity())));
            }
        }

        return total;
    }

    private PurchaseResponse.TicketResponse convertToTicketResponse(Ticket ticket) {
        return new PurchaseResponse.TicketResponse(
                ticket.getTicketId(),
                ticket.getEventName(),
                ticket.getEventDateTime().toString(),
                ticket.getLocation(),
                ticket.getZoneId(),
                ticket.getSeatNumber(),
                ticket.getPricePaid().toPlainString()
        );
    }

    private PurchaseResponse handleIdempotentResponse(IdempotencyKey existingKey, PurchaseRequest request) {
        String newContent = idempotencyService.toJson(request);
        if (!newContent.equals(existingKey.getRequestContent())) {
            throw new PurchaseException("IDEMPOTENCY_KEY_REUSED",
                    "La clave de idempotencia ya fue utilizada con otro contenido.");
        }

        if ("SUCCESS".equals(existingKey.getResponseStatus())) {
            return fromJson(existingKey.getResponseContent(), PurchaseResponse.class);
        }

        if ("INVENTORY_UNAVAILABLE".equals(existingKey.getResponseStatus())) {
            ErrorResponseWithDetails detailedError = fromJson(
                    existingKey.getResponseContent(), ErrorResponseWithDetails.class);
            if (detailedError != null && detailedError.getDetails() != null) {
                throw new PurchaseException(
                        detailedError.getCode(),
                        detailedError.getMessage(),
                        detailedError.getDetails()
                );
            }
        }

        ErrorResponse error = fromJson(existingKey.getResponseContent(), ErrorResponse.class);
        if (error != null) {
            throw new PurchaseException(error.getCode(), error.getMessage());
        }

        throw new PurchaseException(existingKey.getResponseStatus(), "Error idempotente almacenado.");
    }

    private <T> T fromJson(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, clazz);
        } catch (Exception e) {
            return null;
        }
    }

    public static class PurchaseException extends RuntimeException {
        private final String code;
        private final InventoryUnavailableDetails details;

        public PurchaseException(String code, String message) {
            super(message);
            this.code = code;
            this.details = null;
        }

        public PurchaseException(String code, String message, InventoryUnavailableDetails details) {
            super(message);
            this.code = code;
            this.details = details;
        }

        public String getCode() {
            return code;
        }

        public InventoryUnavailableDetails getDetails() {
            return details;
        }
    }
}