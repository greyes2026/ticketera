package com.ticketera.ventas.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.domain.*;
import com.ticketera.ventas.dto.InitializationCommand;
import com.ticketera.ventas.dto.InitializationResult;
import com.ticketera.ventas.persistence.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

@Service
public class InventoryTransactionHelper {
    private static final Logger logger = LoggerFactory.getLogger(InventoryTransactionHelper.class);

    private final InventoryConfigurationRepository configRepository;
    private final InventoryZoneRepository zoneRepository;
    private final NumberedSeatRepository seatRepository;
    private final InitializationHistoryRepository historyRepository;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;

    public InventoryTransactionHelper(
            InventoryConfigurationRepository configRepository,
            InventoryZoneRepository zoneRepository,
            NumberedSeatRepository seatRepository,
            InitializationHistoryRepository historyRepository,
            OutboxRepository outboxRepository,
            ObjectMapper objectMapper,
            JdbcTemplate jdbcTemplate) {
        this.configRepository = configRepository;
        this.zoneRepository = zoneRepository;
        this.seatRepository = seatRepository;
        this.historyRepository = historyRepository;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public InitializationResult performInitialization(InitializationCommand command) throws ValidationException {
        logger.debug("Starting initialization transaction: eventId={}, version={}", 
                command.eventId(), command.configurationVersion());

        // Step 1: Validate command
        validateCommand(command);

        // Step 2: Check idempotency - same ckey composite (event + version + attempt + retry)
        var existingHistory = historyRepository
                .findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber(
                        command.eventId(), command.configurationVersion(),
                        command.attemptId(), command.retryNumber());

        if (existingHistory.isPresent()) {
            logger.debug("Redelivery detected: returning historical result");
            return InitializationHistoryHelper.resultFromHistory(existingHistory.get());
        }

        // Step 3: Check if version already successfully initialized (new attempt, different attemptId)
        var previousSuccess = historyRepository
                .findFirstByEventIdAndConfigurationVersionAndStatusOrderByCreatedAtDesc(
                        command.eventId(), command.configurationVersion(), "SUCCESS");

        if (previousSuccess.isPresent()) {
            logger.debug("Version already successfully initialized: returning SUCCESS historical result");
            // Record this new attempt's retrieval without mutation
            InitializationHistory newAttemptHistory = new InitializationHistory();
            newAttemptHistory.setEventId(command.eventId());
            newAttemptHistory.setConfigurationVersion(command.configurationVersion());
            newAttemptHistory.setAttemptId(command.attemptId());
            newAttemptHistory.setRetryNumber(command.retryNumber());
            newAttemptHistory.setCorrelationId(command.correlationId());
            newAttemptHistory.setStatus("SUCCESS");
            newAttemptHistory.setReason(null);
            newAttemptHistory.setMessage(null);
            historyRepository.save(newAttemptHistory);

            try {
                persistResultInOutbox(command, "SUCCESS", null, null);
            } catch (JsonProcessingException e) {
                throw new RuntimeException("Failed to persist result to outbox", e);
            }

            return new InitializationResult(
                    command.eventId(),
                    command.configurationVersion(),
                    command.attemptId(),
                    command.correlationId(),
                    command.retryNumber(),
                    "SUCCESS",
                    null,
                    null
            );
        }

        // Step 4: Lock the latest existing version (coordinates with sales close and purchases)
        // and check if the command version is obsolete against it
        var previousVersion = lockLatestVersion(command.eventId());
        if (previousVersion.isPresent() && command.configurationVersion() < previousVersion.get().getConfigurationVersion()) {
            logger.warn("Version is obsolete: eventId={}, version={}, maxVersion={}", 
                    command.eventId(), command.configurationVersion(), previousVersion.get().getConfigurationVersion());
            throw new ValidationException("Existe una versión posterior vigente.");
        }

        // Step 5: Check if the locked latest version has sales
        if (previousVersion.isPresent()) {
            // Note: hasSales will propagate exceptions if BD query fails
            if (hasSales(previousVersion.get())) {
                logger.warn("Previous version has sales: cannot replace. eventId={}, version={}",
                        command.eventId(), command.configurationVersion());
                throw new ValidationException("No se puede cambiar la configuración. Existen ventas de la versión anterior.");
            }
        }

        // Step 6: Atomic replacement
        logger.debug("Creating new configuration: eventId={}, version={}", 
                command.eventId(), command.configurationVersion());

        // Delete old zones and seats for this version (cleanup if re-initializing same version)
        zoneRepository.deleteByEventIdAndConfigurationVersion(command.eventId(), command.configurationVersion());

        // Create new configuration
        InventoryConfiguration newConfig = new InventoryConfiguration();
        newConfig.setEventId(command.eventId());
        newConfig.setConfigurationVersion(command.configurationVersion());
        newConfig.setSalesEnabled(false);
        newConfig.setClosed(false);
        newConfig.setEventName(command.event().name());
        if (command.event().startsAt() != null) {
            newConfig.setStartsAt(java.time.OffsetDateTime.parse(command.event().startsAt()));
        }
        newConfig.setLocation(command.event().location());
        configRepository.save(newConfig);

        // Insert zones and seats
        for (InitializationCommand.ZoneData zoneData : command.zones()) {
            InventoryZone zone = new InventoryZone();
            zone.setInventoryConfiguration(newConfig);
            zone.setEventId(command.eventId());
            zone.setConfigurationVersion(command.configurationVersion());
            zone.setZoneId(zoneData.zoneId());
            zone.setPriceARS(new BigDecimal(zoneData.priceARS()));
            zone.setZoneType(zoneData.type());
            zone.setCapacity(zoneData.capacity());
            zone.setAvailableCapacity(zoneData.capacity());
            zoneRepository.save(zone);

            // Create numbered seats if applicable
            if ("NUMBERED".equals(zoneData.type()) && zoneData.seatNumbers() != null) {
                for (Integer seatNumber : zoneData.seatNumbers()) {
                    NumberedSeat seat = new NumberedSeat();
                    seat.setZone(zone);
                    seat.setEventId(command.eventId());
                    seat.setConfigurationVersion(command.configurationVersion());
                    seat.setZoneCode(zoneData.zoneId());
                    seat.setSeatNumber(seatNumber);
                    seat.setAvailable(true);
                    seatRepository.save(seat);
                }
            }
        }

        // Step 7: Record success in initialization_history
        InitializationHistory successHistory = new InitializationHistory();
        successHistory.setEventId(command.eventId());
        successHistory.setConfigurationVersion(command.configurationVersion());
        successHistory.setAttemptId(command.attemptId());
        successHistory.setRetryNumber(command.retryNumber());
        successHistory.setCorrelationId(command.correlationId());
        successHistory.setStatus("SUCCESS");
        successHistory.setReason(null);
        successHistory.setMessage(null);
        historyRepository.save(successHistory);

        // Step 8: Persist response in outbox
        try {
            persistResultInOutbox(command, "SUCCESS", null, null);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to persist result to outbox", e);
        }

        logger.info("Initialization successful: eventId={}, version={}", 
                command.eventId(), command.configurationVersion());

        return new InitializationResult(
                command.eventId(),
                command.configurationVersion(),
                command.attemptId(),
                command.correlationId(),
                command.retryNumber(),
                "SUCCESS",
                null,
                null
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public InitializationResult persistTechnicalError(InitializationCommand command, String errorMessage) {
        logger.debug("Persisting technical error in separate transaction: eventId={}, version={}", 
                command.eventId(), command.configurationVersion());

        InitializationHistory errorHistory = new InitializationHistory();
        errorHistory.setEventId(command.eventId());
        errorHistory.setConfigurationVersion(command.configurationVersion());
        errorHistory.setAttemptId(command.attemptId());
        errorHistory.setRetryNumber(command.retryNumber());
        errorHistory.setCorrelationId(command.correlationId());
        errorHistory.setStatus("TECHNICAL_ERROR");
        errorHistory.setReason("PROCESSING_ERROR");
        errorHistory.setMessage(errorMessage);
        historyRepository.save(errorHistory);

        try {
            persistResultInOutbox(command, "TECHNICAL_ERROR", "PROCESSING_ERROR", errorMessage);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to persist technical error to outbox", e);
        }

        logger.debug("Technical error persisted: eventId={}, version={}", 
                command.eventId(), command.configurationVersion());

        return new InitializationResult(
                command.eventId(),
                command.configurationVersion(),
                command.attemptId(),
                command.correlationId(),
                command.retryNumber(),
                "TECHNICAL_ERROR",
                "PROCESSING_ERROR",
                errorMessage
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public InitializationResult persistRejection(InitializationCommand command, String reason, String message) {
        InitializationHistory rejection = new InitializationHistory();
        rejection.setEventId(command.eventId());
        rejection.setConfigurationVersion(command.configurationVersion());
        rejection.setAttemptId(command.attemptId());
        rejection.setRetryNumber(command.retryNumber());
        rejection.setCorrelationId(command.correlationId());
        rejection.setStatus("REJECTED");
        rejection.setReason(reason);
        rejection.setMessage(message);
        historyRepository.save(rejection);

        try {
            persistResultInOutbox(command, "REJECTED", reason, message);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to persist rejection to outbox", e);
        }

        return new InitializationResult(
                command.eventId(),
                command.configurationVersion(),
                command.attemptId(),
                command.correlationId(),
                command.retryNumber(),
                "REJECTED",
                reason,
                message
        );
    }

    private void validateCommand(InitializationCommand command) throws ValidationException {
        if (command.zones() == null || command.zones().isEmpty()) {
            throw new ValidationException("Lista de zonas vacía");
        }

        Set<String> zoneIds = new HashSet<>();
        for (InitializationCommand.ZoneData zone : command.zones()) {
            if (!zoneIds.add(zone.zoneId())) {
                throw new ValidationException("Zona duplicada: " + zone.zoneId());
            }

            if ("NUMBERED".equals(zone.type()) && zone.seatNumbers() != null) {
                Set<Integer> seats = new HashSet<>();
                for (Integer seat : zone.seatNumbers()) {
                    if (!seats.add(seat)) {
                        throw new ValidationException("Asiento duplicado en zona " + zone.zoneId());
                    }
                }
            }
        }
    }

    // Locks the max version row and revalidates the max after acquiring the lock; if another
    // transaction committed a newer version while waiting, locks that one instead.
    private Optional<InventoryConfiguration> lockLatestVersion(String eventId) {
        Optional<Integer> max = configRepository.findMaxConfigurationVersionByEventId(eventId);
        while (max.isPresent()) {
            Optional<InventoryConfiguration> locked =
                    configRepository.findByEventIdAndConfigurationVersionForUpdate(eventId, max.get());
            Optional<Integer> current = configRepository.findMaxConfigurationVersionByEventId(eventId);
            if (current.equals(max)) {
                if (locked.isEmpty()) {
                    throw new IllegalStateException("No se pudo bloquear la versión máxima existente: eventId="
                            + eventId + ", version=" + max.get());
                }
                return locked;
            }
            max = current;
        }
        return Optional.empty();
    }

    private boolean hasSales(InventoryConfiguration config) {
        logger.debug("Checking for sales on previous version: eventId={}, version={}", 
                config.getEventId(), config.getConfigurationVersion());
        // Query purchases table to check if previous version has any sales.
        // This call is within a transaction context.
        // If the query fails, the exception will propagate up and cause transaction rollback.
        String sql = "SELECT EXISTS(SELECT 1 FROM purchases WHERE event_id = ? AND configuration_version = ?)";
        Boolean result = jdbcTemplate.queryForObject(sql, Boolean.class, 
                config.getEventId(), config.getConfigurationVersion());
        return result != null && result;
    }

    private void persistResultInOutbox(InitializationCommand command, String status, String reason, String message) 
            throws JsonProcessingException {
        InitializationResult result = new InitializationResult(
                command.eventId(),
                command.configurationVersion(),
                command.attemptId(),
                command.correlationId(),
                command.retryNumber(),
                status,
                reason,
                message
        );

        Outbox outboxEntry = new Outbox();
        outboxEntry.setEventId(command.eventId());
        outboxEntry.setCorrelationId(command.correlationId());
        outboxEntry.setMessageType("InitializationResult");
        outboxEntry.setRoutingKey("inventory.initialization.result");
        outboxEntry.setMessagePayload(objectMapper.writeValueAsString(result));
        outboxEntry.setPublished(false);
        outboxRepository.save(outboxEntry);
    }
}
