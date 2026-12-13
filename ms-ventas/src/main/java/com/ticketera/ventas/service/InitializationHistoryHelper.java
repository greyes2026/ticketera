package com.ticketera.ventas.service;

import com.ticketera.ventas.domain.InitializationHistory;
import com.ticketera.ventas.dto.InitializationResult;

public class InitializationHistoryHelper {
    public static InitializationResult resultFromHistory(InitializationHistory history) {
        return new InitializationResult(
                history.getEventId(),
                history.getConfigurationVersion(),
                history.getAttemptId(),
                history.getCorrelationId(),
                history.getRetryNumber(),
                history.getStatus(),
                history.getReason(),
                history.getMessage()
        );
    }
}
