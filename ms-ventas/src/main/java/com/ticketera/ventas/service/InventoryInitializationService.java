package com.ticketera.ventas.service;

import com.ticketera.ventas.dto.InitializationCommand;
import com.ticketera.ventas.dto.InitializationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class InventoryInitializationService {
    private static final Logger logger = LoggerFactory.getLogger(InventoryInitializationService.class);

    private final InventoryTransactionHelper transactionHelper;

    public InventoryInitializationService(InventoryTransactionHelper transactionHelper) {
        this.transactionHelper = transactionHelper;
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
            return transactionHelper.persistRejection(command, reason, message);
        } catch (Exception e) {
            logger.error("Failed to record rejection: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to record rejection", e);
        }
    }
}
