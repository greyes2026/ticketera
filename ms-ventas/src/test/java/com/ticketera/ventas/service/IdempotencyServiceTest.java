
package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.persistence.IdempotencyKeyRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    @Mock
    private IdempotencyKeyRepository repository;

    @Mock
    private IdempotencyReservationWriter reservationWriter;

    @Mock
    private ObjectMapper objectMapper;

    @Test
    void recuperacionDevuelveLaCantidadDeReservasEliminadas() {
        IdempotencyService service = new IdempotencyService(
                repository,
                reservationWriter,
                objectMapper
        );

        when(repository.deleteAllProcessingReservations()).thenReturn(3);

        int recovered = service.recoverAbandonedReservations();

        assertEquals(3, recovered);
        verify(repository).deleteAllProcessingReservations();
        verifyNoInteractions(reservationWriter, objectMapper);
    }
}
