package com.ticketera.ventas.service;

import com.ticketera.ventas.dto.InitializationCommand;
import com.ticketera.ventas.dto.InitializationResult;
import com.ticketera.ventas.persistence.InitializationHistoryRepository;
import com.ticketera.ventas.persistence.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class InventoryInitializationService {
    private static final Logger logger = LoggerFactory.getLogger(InventoryInitializationService.class);

    private final InventoryTransactionHelper transactionHelper;
    private final InitializationHistoryRepository historyRepository;
    private final OutboxRepository outboxRepository;

    public InventoryInitializationService(
            InventoryTransactionHelper transactionHelper,
            InitializationHistoryRepository historyRepository,
            OutboxRepository outboxRepository) {
        this.transactionHelper = transactionHelper;
        this.historyRepository = historyRepository;
        this.outboxRepository = outboxRepository;
    }

    public InitializationResult process(InitializationCommand command) {
        logger.debug("Processing initialization command: eventId={}, version={}, attemptId={}, retryNumber={}",
                command.eventId(), command.configurationVersion(), command.attemptId(), command.retryNumber());

        try {
            return transactionHelper.performInitialization(command);
        } catch (ValidationException e) {
            logger.warn("Validation error (permanent rejection): {}", e.getMessage());
            String reason = determineReason(e.getMessage());
            return recordAndReturnRejection(command, reason, e.getMessage());
        } catch (Exception e) {
            logger.error("Technical error during initialization: eventId={}, version={}, error={}",
                    command.eventId(), command.configurationVersion(), e.getMessage(), e);
            try {
                return transactionHelper.persistTechnicalError(command, e.getMessage());
            } catch (Exception persistError) {
                logger.error("Failed to persist technical error: {}", persistError.getMessage(), persistError);
                throw new RuntimeException("Failed to persist technical error result", persistError);
            }
        }
    }

    private String determineReason(String message) {
        if (message != null && message.contains("versión posterior")) {
            return "OBSOLETE_VERSION";
        }
        return "INVALID_CONFIGURATION";
    }

    private InitializationResult recordAndReturnRejection(InitializationCommand command, String reason, String message) {
        try {
            var rejection = new com.ticketera.ventas.domain.InitializationHistory();
            rejection.setEventId(command.eventId());
            rejection.setConfigurationVersion(command.configurationVersion());
            rejection.setAttemptId(command.attemptId());
            rejection.setRetryNumber(command.retryNumber());
            rejection.setCorrelationId(command.correlationId());
            rejection.setStatus("REJECTED");
            rejection.setReason(reason);
            rejection.setMessage(message);
            historyRepository.save(rejection);

            persistResultInOutbox(command, "REJECTED", reason, message);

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
        } catch (Exception e) {
            logger.error("Failed to record rejection: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to record rejection", e);
        }
    }

    private void persistResultInOutbox(InitializationCommand command, String status, String reason, String message) {
        try {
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

            var outboxEntry = new com.ticketera.ventas.domain.Outbox();
            outboxEntry.setEventId(command.eventId());
            outboxEntry.setCorrelationId(command.correlationId());
            outboxEntry.setMessageType("InitializationResult");
            outboxEntry.setRoutingKey("inventory.initialization.result");
            outboxEntry.setMessagePayload(new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(result));
            outboxEntry.setPublished(false);
            outboxRepository.save(outboxEntry);
        } catch (Exception e) {
            logger.error("Failed to persist result to outbox: {}", e.getMessage(), e);
            throw new RuntimeException("Outbox persistence failed", e);
        }
    }
}
