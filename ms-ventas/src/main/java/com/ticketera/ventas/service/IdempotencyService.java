package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.domain.IdempotencyKey;
import com.ticketera.ventas.dto.ErrorResponse;
import com.ticketera.ventas.dto.ErrorResponseWithDetails;
import com.ticketera.ventas.dto.PurchaseRequest;
import com.ticketera.ventas.dto.PurchaseResponse;
import com.ticketera.ventas.persistence.IdempotencyKeyRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
public class IdempotencyService {

    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final IdempotencyReservationWriter reservationWriter;
    private final ObjectMapper objectMapper;

    public IdempotencyService(IdempotencyKeyRepository idempotencyKeyRepository,
                              IdempotencyReservationWriter reservationWriter,
                              ObjectMapper objectMapper) {
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.reservationWriter = reservationWriter;
        this.objectMapper = objectMapper;
    }

    /**
     * Reserva el estado PROCESSING en una transacción independiente (REQUIRES_NEW).
     * Captura DataIntegrityViolationException fuera de la transacción de escritura
     * para no dejar una transacción marcada como rollback-only.
     */
    public Optional<UUID> reserveProcessing(String clientId, String idempotencyKey,
                                            PurchaseRequest request, String correlationId) {
        if (idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey).isPresent()) {
            return Optional.empty();
        }

        try {
            return Optional.ofNullable(reservationWriter.insertProcessing(
                    clientId,
                    idempotencyKey,
                    toJson(request),
                    correlationId
            ));
        } catch (DataIntegrityViolationException ex) {
            return Optional.empty();
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean releaseProcessing(UUID reservationId, String clientId, String idempotencyKey) {
        return idempotencyKeyRepository.deleteProcessingReservation(
                reservationId, clientId, idempotencyKey) == 1;
    }

    /**
     * Elimina las reservas PROCESSING abandonadas durante una ejecución anterior.
     * Se ejecuta en una transacción independiente (REQUIRES_NEW).
     *
     * @return cantidad de reservas eliminadas.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int recoverAbandonedReservations() {
        return idempotencyKeyRepository.deleteAllProcessingReservations();
    }

    /**
     * Guarda el resultado exitoso dentro de la misma transacción que confirma la compra.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void storeSuccessInCurrentTransaction(String clientId, String idempotencyKey,
                                                 PurchaseResponse response) {
        idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey).ifPresent(key -> {
            key.setResponseStatus("SUCCESS");
            key.setResponseContent(toJson(response));
            key.setProcessingCorrelationId(null);
            key.setProcessingStartedAt(null);
            idempotencyKeyRepository.save(key);
        });
    }

    /**
     * Guarda un rechazo funcional en una transacción independiente (REQUIRES_NEW)
     * para que persista aun cuando la transacción de compra haga rollback.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void storeError(String clientId, String idempotencyKey,
                           String errorCode, String errorMessage) {
        idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey).ifPresent(key -> {
            key.setResponseStatus(errorCode);
            ErrorResponse error = new ErrorResponse(errorCode, errorMessage, "");
            key.setResponseContent(toJson(error));
            key.setProcessingCorrelationId(null);
            key.setProcessingStartedAt(null);
            idempotencyKeyRepository.save(key);
        });
    }

    /**
     * Guarda un rechazo funcional con detalles (por ejemplo, INVENTORY_UNAVAILABLE)
     * en una transacción independiente (REQUIRES_NEW).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void storeErrorWithDetails(String clientId, String idempotencyKey,
                                      String errorCode, String errorMessage,
                                      ErrorResponseWithDetails details) {
        idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey).ifPresent(key -> {
            key.setResponseStatus(errorCode);
            Object payload = details != null
                    ? details
                    : new ErrorResponse(errorCode, errorMessage, "");
            key.setResponseContent(toJson(payload));
            key.setProcessingCorrelationId(null);
            key.setProcessingStartedAt(null);
            idempotencyKeyRepository.save(key);
        });
    }

    @Transactional(readOnly = true)
    public Optional<IdempotencyKey> checkExisting(String clientId, String idempotencyKey) {
        return idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey);
    }

    public String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "";
        }
    }
}

@Component
class IdempotencyReservationWriter {

    private final IdempotencyKeyRepository idempotencyKeyRepository;

    IdempotencyReservationWriter(IdempotencyKeyRepository idempotencyKeyRepository) {
        this.idempotencyKeyRepository = idempotencyKeyRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID insertProcessing(String clientId, String idempotencyKey,
                                 String requestContent, String correlationId) {
        if (idempotencyKeyRepository.findByClientIdAndKey(clientId, idempotencyKey).isPresent()) {
            return null;
        }

        IdempotencyKey key = new IdempotencyKey();
        key.setClientId(clientId);
        key.setKey(idempotencyKey);
        key.setRequestContent(requestContent);
        key.setResponseStatus("PROCESSING");
        key.setProcessingCorrelationId(correlationId);
        key.setProcessingStartedAt(OffsetDateTime.now());

        idempotencyKeyRepository.saveAndFlush(key);
        return key.getId();
    }
}
