package com.ticketera.eventos.catalog;

import com.ticketera.eventos.catalog.CatalogInvalidationOutboxStore.PendingInvalidation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogInvalidationProcessorTest {

    private static final Duration RETRY_DELAY = Duration.ofSeconds(5);

    @Mock private CatalogInvalidationOutboxStore store;
    @Mock private CatalogCachePropagator propagator;
    @Mock private PlatformTransactionManager transactionManager;

    private CatalogInvalidationProcessor processor;

    @BeforeEach
    void setUp() {
        processor = new CatalogInvalidationProcessor(store, propagator, transactionManager, 100, RETRY_DELAY);
    }

    @Test
    void nothingPendingDoesNotTouchRedis() {
        when(store.lockPending(100)).thenReturn(List.of());

        assertEquals(0, processor.processPending());

        verifyNoInteractions(propagator);
    }

    @Test
    void propagatesHighestGenerationOfBatchEvenWhenRowsArriveOutOfOrder() {
        when(store.lockPending(100)).thenReturn(List.of(
                new PendingInvalidation(17, 7), new PendingInvalidation(13, 3), new PendingInvalidation(15, 5)));

        assertEquals(3, processor.processPending());

        verify(propagator).propagate(7);
        verify(store).markProcessed(List.of(17L, 13L, 15L));
        verify(store, never()).markFailed(any(), any(), any());
        verify(transactionManager).commit(any());
    }

    @Test
    void redisFailureLeavesNotificationsPendingForRetryWithoutSensitiveDetail() {
        when(store.lockPending(100)).thenReturn(List.of(new PendingInvalidation(1, 1), new PendingInvalidation(2, 2)));
        when(propagator.propagate(2)).thenThrow(
                new RedisConnectionFailureException("Unable to connect to 127.0.0.1:6380"));

        assertEquals(0, processor.processPending());

        verify(store).markFailed(List.of(1L, 2L), RETRY_DELAY, "RedisConnectionFailureException");
        verify(store, never()).markProcessed(any());
        // Se confirma solo el registro del fallo; las filas siguen sin processed_at.
        verify(transactionManager).commit(any());
    }

    @Test
    void notificationsAreDeliveredOnceRedisRecovers() {
        List<PendingInvalidation> pending = List.of(new PendingInvalidation(1, 4));
        when(store.lockPending(100)).thenReturn(pending, pending);
        when(propagator.propagate(4))
                .thenThrow(new RedisConnectionFailureException("caído"))
                .thenReturn(4L);

        assertEquals(0, processor.processPending());
        assertEquals(1, processor.processPending());

        verify(store).markFailed(List.of(1L), RETRY_DELAY, "RedisConnectionFailureException");
        verify(store).markProcessed(List.of(1L));
    }

    @Test
    void failureAfterPropagationRollsBackSoRedeliveryIsRepeatedIdempotently() {
        List<PendingInvalidation> pending = List.of(new PendingInvalidation(1, 9));
        when(store.lockPending(100)).thenReturn(pending, pending);
        when(propagator.propagate(9)).thenReturn(9L);
        doThrow(new DataAccessResourceFailureException("db"))
                .doNothing()
                .when(store).markProcessed(List.of(1L));

        assertThrows(DataAccessResourceFailureException.class, () -> processor.processPending());
        verify(transactionManager).rollback(any());

        assertEquals(1, processor.processPending());
        verify(propagator, times(2)).propagate(9);
    }

    @Test
    void schedulerKeepsRunningWhenCycleFails() {
        CatalogInvalidationProcessor failing = mock(CatalogInvalidationProcessor.class);
        when(failing.processPending()).thenThrow(new DataAccessResourceFailureException("db"));

        assertDoesNotThrow(() -> new CatalogInvalidationScheduler(failing).propagatePendingInvalidations());
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThrows(IllegalArgumentException.class, () ->
                new CatalogInvalidationProcessor(store, propagator, transactionManager, 0, RETRY_DELAY));
        assertThrows(IllegalArgumentException.class, () ->
                new CatalogInvalidationProcessor(store, propagator, transactionManager, 1, Duration.ofSeconds(-1)));
        verify(propagator, never()).propagate(anyLong());
    }
}
