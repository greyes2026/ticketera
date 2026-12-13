
package com.ticketera.ventas.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SalesInitializationRunnerTest {

    @Mock
    private IdempotencyService idempotencyService;

    @Test
    void recuperacionExitosaAbreLaBarreraDeInicializacion() throws Exception {
        SalesInitializationState initializationState = new SalesInitializationState();
        SalesInitializationRunner runner =
                new SalesInitializationRunner(idempotencyService, initializationState);

        when(idempotencyService.recoverAbandonedReservations()).thenReturn(3);

        assertFalse(initializationState.isReady());

        runner.run(null);

        assertTrue(initializationState.isReady());
        verify(idempotencyService).recoverAbandonedReservations();
    }

    @Test
    void recuperacionFallidaMantieneCerradaLaBarrera() {
        SalesInitializationState initializationState = new SalesInitializationState();
        SalesInitializationRunner runner =
                new SalesInitializationRunner(idempotencyService, initializationState);

        when(idempotencyService.recoverAbandonedReservations())
                .thenThrow(new RuntimeException("Error de recuperación"));

        assertThrows(RuntimeException.class, () -> runner.run(null));

        assertFalse(initializationState.isReady());
        verify(idempotencyService).recoverAbandonedReservations();
    }
}
