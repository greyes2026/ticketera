package com.ticketera.eventos.service;

import com.ticketera.eventos.catalog.CatalogInvalidationRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.client.SalesCloseClient;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.domain.EventPublication;
import com.ticketera.eventos.dto.InitializationResult;
import com.ticketera.eventos.dto.SalesCloseResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.exception.SalesCloseException;
import com.ticketera.eventos.persistence.EventPublicationRepository;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.persistence.EventZoneRepository;
import com.ticketera.eventos.persistence.OutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UnpublicationServiceTest {

    @Mock
    private EventRepository eventRepository;

    @Mock
    private EventZoneRepository eventZoneRepository;

    @Mock
    private SalesCloseClient salesCloseClient;

    @Mock
    private EventPublicationRepository publicationRepository;

    @Mock
    private OutboxRepository outboxRepository;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private CatalogInvalidationRecorder catalogInvalidationRecorder;

    private UnpublicationService service;
    private EventPublicationService publicationService;

    @BeforeEach
    void setUp() {
        service = new UnpublicationService(eventRepository, salesCloseClient, catalogInvalidationRecorder);
        publicationService = new EventPublicationService(
                eventRepository,
                eventZoneRepository,
                publicationRepository,
                outboxRepository,
                objectMapper,
                catalogInvalidationRecorder,
                Duration.ofSeconds(30),
                "inventory.initialize",
                "event.published",
                "events.dlq"
        );
    }

    private Event createEvent(String eventId, String status, String ownerId, Integer version) {
        Event event = new Event();
        event.setId(UUID.randomUUID());
        event.setEventId(eventId);
        event.setStatus(status);
        event.setOwnerId(ownerId);
        event.setConfigurationVersion(version);
        event.setCreatedAt(OffsetDateTime.now());
        event.setUpdatedAt(OffsetDateTime.now());
        return event;
    }

    @Test
    void testPrepareUnpublicationFromBorrador() {
        String eventId = "evt-001";
        Event event = createEvent(eventId, "BORRADOR", "user-123", 1);
        when(eventRepository.findByEventId(eventId)).thenReturn(Optional.of(event));

        assertDoesNotThrow(() ->
                service.prepareUnpublication(eventId, "user-123", List.of("User")));
        verify(eventRepository, times(1)).findByEventId(eventId);
    }

    @Test
    void testPrepareUnpublicationFromPublicado() {
        String eventId = "evt-002";
        Event event = createEvent(eventId, "PUBLICADO", "user-123", 1);
        when(eventRepository.findByEventId(eventId)).thenReturn(Optional.of(event));

        assertDoesNotThrow(() ->
                service.prepareUnpublication(eventId, "user-123", List.of("User")));
        verify(eventRepository, times(1)).findByEventId(eventId);
    }

    @Test
    void testPrepareUnpublicationFromErrorPublicacion() {
        String eventId = "evt-003";
        Event event = createEvent(eventId, "ERROR_PUBLICACION", "user-123", 1);
        when(eventRepository.findByEventId(eventId)).thenReturn(Optional.of(event));

        assertDoesNotThrow(() ->
                service.prepareUnpublication(eventId, "user-123", List.of("User")));
        verify(eventRepository, times(1)).findByEventId(eventId);
    }

    @Test
    void testPrepareUnpublicationFromPendientePublicacion() {
        String eventId = "evt-004";
        Event event = createEvent(eventId, "PENDIENTE_PUBLICACION", "user-123", 1);
        when(eventRepository.findByEventId(eventId)).thenReturn(Optional.of(event));

        EventStateConflictException exception = assertThrows(EventStateConflictException.class, () ->
                service.prepareUnpublication(eventId, "user-123", List.of("User")));
        assertTrue(exception.getMessage().contains("PENDIENTE_PUBLICACION"));
    }

    @Test
    void testPrepareUnpublicationFromFinalizado() {
        String eventId = "evt-005";
        Event event = createEvent(eventId, "FINALIZADO", "user-123", 1);
        when(eventRepository.findByEventId(eventId)).thenReturn(Optional.of(event));

        EventStateConflictException exception = assertThrows(EventStateConflictException.class, () ->
                service.prepareUnpublication(eventId, "user-123", List.of("User")));
        assertTrue(exception.getMessage().contains("FINALIZADO"));
    }

    @Test
    void testPrepareUnpublicationNotFound() {
        String eventId = "evt-999";
        when(eventRepository.findByEventId(eventId)).thenReturn(Optional.empty());

        EventNotFoundException exception = assertThrows(EventNotFoundException.class, () ->
                service.prepareUnpublication(eventId, "user-123", List.of("User")));
        assertTrue(exception.getMessage().contains("no encontrado"));
    }

    @Test
    void testPrepareUnpublicationForbidden() {
        String eventId = "evt-006";
        Event event = createEvent(eventId, "BORRADOR", "user-456", 1);
        when(eventRepository.findByEventId(eventId)).thenReturn(Optional.of(event));

        EventNotFoundException exception = assertThrows(EventNotFoundException.class, () ->
                service.prepareUnpublication(eventId, "user-123", List.of("User")));
        assertTrue(exception.getMessage().contains("Acceso denegado"));
    }

    @Test
    void testPrepareUnpublicationAsAdmin() {
        String eventId = "evt-007";
        Event event = createEvent(eventId, "BORRADOR", "user-456", 1);
        when(eventRepository.findByEventId(eventId)).thenReturn(Optional.of(event));

        assertDoesNotThrow(() ->
                service.prepareUnpublication(eventId, "admin-user", List.of("ADMINISTRADOR")));
    }

    @Test
    void testAdminCanUnpublishPublishedEventWithoutOwningIt() {
        String eventId = "evt-018";
        Event event = createEvent(eventId, "PUBLICADO", "owner-123", 1);
        List<String> roles = List.of("ADMINISTRADOR");
        when(eventRepository.findByEventId(eventId)).thenReturn(Optional.of(event));
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));

        service.prepareUnpublication(eventId, "admin-user", roles);
        service.persistUnpublication(eventId, "admin-user", roles, "PUBLICADO", 1);

        assertEquals("BORRADOR", event.getStatus());
        verify(eventRepository).save(event);
    }

    @Test
    void testUnpublishFromError() {
        String eventId = "evt-008";
        Event event = createEvent(eventId, "ERROR_PUBLICACION", "user-123", 1);
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));

        service.unpublishFromError(eventId, "user-123", List.of("User"));

        assertEquals("BORRADOR", event.getStatus());
        verify(eventRepository, times(1)).save(event);
    }

    @Test
    void testAdminCanUnpublishFromErrorWithoutOwningIt() {
        String eventId = "evt-019";
        Event event = createEvent(eventId, "ERROR_PUBLICACION", "owner-123", 1);
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));

        service.unpublishFromError(eventId, "admin-user", List.of("ADMINISTRADOR"));

        assertEquals("BORRADOR", event.getStatus());
        verify(eventRepository).save(event);
    }

    @Test
    void testUnpublishFromErrorInvalidState() {
        String eventId = "evt-009";
        Event event = createEvent(eventId, "PUBLICADO", "user-123", 1);
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));

        EventStateConflictException exception = assertThrows(EventStateConflictException.class, () ->
                service.unpublishFromError(eventId, "user-123", List.of("User")));
        assertTrue(exception.getMessage().contains("ERROR_PUBLICACION"));
    }

    @Test
    void testPersistUnpublicationSuccess() {
        String eventId = "evt-010";
        Event event = createEvent(eventId, "PUBLICADO", "user-123", 1);
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));

        service.persistUnpublication(eventId, "user-123", List.of("User"), "PUBLICADO", 1);

        assertEquals("BORRADOR", event.getStatus());
        verify(eventRepository, times(1)).save(event);
    }

    @Test
    void testPersistUnpublicationConcurrentStateChange() {
        String eventId = "evt-011";
        Event event = createEvent(eventId, "PENDIENTE_PUBLICACION", "user-123", 1);
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                service.persistUnpublication(eventId, "user-123", List.of("User"), "PUBLICADO", 1));
        assertEquals("EVENT_STATE_CONFLICT", exception.getCode());
        assertTrue(exception.getMessage().contains("cambió de estado concurrentemente"));
        verify(eventRepository, never()).save(any());
    }

    @Test
    void testPersistUnpublicationConcurrentVersionChange() {
        String eventId = "evt-012";
        Event event = createEvent(eventId, "PUBLICADO", "user-123", 2);
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                service.persistUnpublication(eventId, "user-123", List.of("User"), "PUBLICADO", 1));
        assertEquals("EVENT_CONFIGURATION_CONFLICT", exception.getCode());
        assertTrue(exception.getMessage().contains("versión de configuración cambió"));
        verify(eventRepository, never()).save(any());
    }

    @Test
    void testCallSalesClose() {
        String eventId = "evt-013";
        SalesCloseResponse response = new SalesCloseResponse("CLOSED", eventId, 1);
        when(salesCloseClient.close(eventId, 1, "Bearer test-jwt")).thenReturn(response);

        SalesCloseResponse result = service.callSalesClose(eventId, 1, "Bearer test-jwt");

        assertEquals("CLOSED", result.status());
        assertEquals(eventId, result.eventId());
        verify(salesCloseClient, times(1)).close(eventId, 1, "Bearer test-jwt");
    }

    @Test
    void testCallSalesCloseThrowsException() {
        String eventId = "evt-014";
        when(salesCloseClient.close(eventId, 1, "Bearer test-jwt"))
                .thenThrow(new SalesCloseException("SALES_CLOSE_UNCONFIRMED", "Network error"));

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                service.callSalesClose(eventId, 1, "Bearer test-jwt"));
        assertEquals("SALES_CLOSE_UNCONFIRMED", exception.getCode());
    }

    @Test
    void testPersistUnpublicationFailure() {
        String eventId = "evt-015";
        Event event = createEvent(eventId, "PUBLICADO", "user-123", 1);
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));
        when(eventRepository.save(any())).thenThrow(new RuntimeException("DB error"));

        RuntimeException exception = assertThrows(RuntimeException.class, () ->
                service.persistUnpublication(eventId, "user-123", List.of("User"), "PUBLICADO", 1));
        assertTrue(exception.getMessage().contains("DB error"));
        verify(eventRepository, times(1)).save(event);
    }

    @Test
    void testLateRejectedResultAfterUnpublishFromError() {
        String eventId = "evt-016";
        
        // Paso 1: Crear evento en ERROR_PUBLICACION
        Event event = createEvent(eventId, "ERROR_PUBLICACION", "user-123", 1);
        
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));
        
        // Paso 2: Despublicar desde ERROR_PUBLICACION a BORRADOR
        service.unpublishFromError(eventId, "user-123", List.of("User"));
        
        assertEquals("BORRADOR", event.getStatus());
        OffsetDateTime updatedAtAfterUnpublish = event.getUpdatedAt();
        verify(eventRepository, times(1)).save(event);
        
        // Paso 3: Simular que llega un resultado REJECTED tardío (desde el intento anterior)
        String oldAttemptId = "old-attempt-123";
        String correlationId = UUID.randomUUID().toString();
        
        // Crear EventPublication con attemptId antiguo
        EventPublication latePublication = new EventPublication(eventId, 1, oldAttemptId, correlationId, 0, EventPublication.PENDING);
        
        // Reset y configura mocks para el resultado tardío
        reset(eventRepository);
        
        // El evento está en BORRADOR
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));
        
        // La EventPublication antigua existe y es encontrada
        when(publicationRepository.findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber(
                eventId, 1, oldAttemptId, 0))
                .thenReturn(Optional.of(latePublication));
        
        // Pero isCurrentAttempt() retorna false porque hay otro attemptId más nuevo
        String currentAttemptId = "current-attempt-new";
        EventPublication currentPublication = new EventPublication(eventId, 1, currentAttemptId, UUID.randomUUID().toString(), 0, EventPublication.PENDING);
        when(publicationRepository.findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(eventId, 1))
                .thenReturn(List.of(currentPublication, latePublication));
        
        InitializationResult rejectedResult = new InitializationResult(
                eventId,
                1,
                oldAttemptId,
                correlationId,
                0,
                "REJECTED",
                "Intentó antes",
                null
        );
        
        // Paso 4: Invocar processResult() con el resultado tardío
        publicationService.processResult(rejectedResult);
        
        // Paso 5: Verificar que el evento sigue en BORRADOR sin cambios
        assertEquals("BORRADOR", event.getStatus());
        assertEquals(1, event.getConfigurationVersion());
        assertEquals(updatedAtAfterUnpublish, event.getUpdatedAt());
        // No debe haber otra invocación a save() porque isCurrentAttempt() retorna false
        verify(eventRepository, never()).save(any());
    }

    @Test
    void testLateSuccessResultAfterUnpublishFromError() {
        String eventId = "evt-017";
        
        // Paso 1: Crear evento en ERROR_PUBLICACION
        Event event = createEvent(eventId, "ERROR_PUBLICACION", "user-123", 1);
        
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));
        
        // Paso 2: Despublicar desde ERROR_PUBLICACION a BORRADOR
        service.unpublishFromError(eventId, "user-123", List.of("User"));
        
        assertEquals("BORRADOR", event.getStatus());
        OffsetDateTime updatedAtAfterUnpublish = event.getUpdatedAt();
        verify(eventRepository, times(1)).save(event);
        
        // Paso 3: Simular que llega un resultado SUCCESS tardío pero con attemptId vigente
        String currentAttemptId = "current-attempt-success";
        String correlationId = UUID.randomUUID().toString();
        
        // Crear EventPublication con attemptId VIGENTE (es el intento actual)
        EventPublication currentPublication = new EventPublication(eventId, 1, currentAttemptId, correlationId, 0, EventPublication.PENDING);
        
        // Reset y configura mocks para el resultado tardío
        reset(eventRepository);
        
        // El evento está en BORRADOR
        when(eventRepository.findByEventIdForUpdate(eventId)).thenReturn(Optional.of(event));
        
        // La EventPublication existe y es encontrada con attemptId actual
        when(publicationRepository.findByEventIdAndConfigurationVersionAndAttemptIdAndRetryNumber(
                eventId, 1, currentAttemptId, 0))
                .thenReturn(Optional.of(currentPublication));
        
        // isCurrentAttempt() retorna true porque currentAttemptId ES el más reciente
        when(publicationRepository.findByEventIdAndConfigurationVersionOrderByCreatedAtDesc(eventId, 1))
                .thenReturn(List.of(currentPublication));
        
        InitializationResult successResult = new InitializationResult(
                eventId,
                1,
                currentAttemptId,
                correlationId,
                0,
                "SUCCESS",
                null,
                null
        );
        
        // Paso 4: Capturar valores de EventPublication antes de processResult()
        String pubStatusBefore = currentPublication.getStatus();
        String pubReasonBefore = currentPublication.getReason();
        String pubMessageBefore = currentPublication.getMessage();
        OffsetDateTime pubUpdatedAtBefore = currentPublication.getUpdatedAt();
        String pubEventIdBefore = currentPublication.getEventId();
        Integer pubConfigVersionBefore = currentPublication.getConfigurationVersion();
        String pubAttemptIdBefore = currentPublication.getAttemptId();
        String pubCorrelationIdBefore = currentPublication.getCorrelationId();
        Integer pubRetryNumberBefore = currentPublication.getRetryNumber();
        
        // Paso 5: Invocar processResult() con el resultado SUCCESS tardío
        // El flujo llegará a processSuccess() porque isCurrentAttempt() retorna true
        publicationService.processResult(successResult);
        
        // Paso 6: Verificar que el evento sigue en BORRADOR sin cambios
        // La guarda en processSuccess() impide cambios porque evento.status es BORRADOR
        // (línea 283-285: !"PENDIENTE_PUBLICACION".equals(event.getStatus()) && !"ERROR_PUBLICACION".equals(event.getStatus()))
        assertEquals("BORRADOR", event.getStatus());
        assertEquals(1, event.getConfigurationVersion());
        assertEquals(updatedAtAfterUnpublish, event.getUpdatedAt());
        
        // Paso 7: Verificar que EventPublication NO fue modificada
        // La guarda de estado en processSuccess() debe impedir cualquier cambio
        assertEquals(EventPublication.PENDING, currentPublication.getStatus(), 
                "EventPublication.status debe permanecer PENDING, no cambiar a SUCCESS");
        assertEquals(pubReasonBefore, currentPublication.getReason(), 
                "EventPublication.reason debe permanecer sin cambios");
        assertEquals(pubMessageBefore, currentPublication.getMessage(), 
                "EventPublication.message debe permanecer sin cambios");
        assertEquals(pubUpdatedAtBefore, currentPublication.getUpdatedAt(), 
                "EventPublication.updatedAt debe permanecer sin cambios");
        assertEquals(pubEventIdBefore, currentPublication.getEventId(), 
                "EventPublication.eventId debe permanecer sin cambios");
        assertEquals(pubConfigVersionBefore, currentPublication.getConfigurationVersion(), 
                "EventPublication.configurationVersion debe permanecer sin cambios");
        assertEquals(pubAttemptIdBefore, currentPublication.getAttemptId(), 
                "EventPublication.attemptId debe permanecer sin cambios");
        assertEquals(pubCorrelationIdBefore, currentPublication.getCorrelationId(), 
                "EventPublication.correlationId debe permanecer sin cambios");
        assertEquals(pubRetryNumberBefore, currentPublication.getRetryNumber(), 
                "EventPublication.retryNumber debe permanecer sin cambios");
        
        // Paso 8: Verificar que NO hay persistencia en ningún repositorio
        // (lo que implícitamente demuestra que processSuccess() fue invocado pero no hizo cambios)
        verify(eventRepository, never()).save(any());
        verify(publicationRepository, never()).save(any());
        verify(outboxRepository, never()).save(any());
    }
}
