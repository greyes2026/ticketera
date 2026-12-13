package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.domain.InventoryConfiguration;
import com.ticketera.ventas.dto.InitializationCommand;
import com.ticketera.ventas.persistence.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InventoryTransactionHelperTest {

    private static final String EVENT_ID = "evt-001";

    @Mock
    private InventoryConfigurationRepository configRepository;
    @Mock
    private InventoryZoneRepository zoneRepository;
    @Mock
    private NumberedSeatRepository seatRepository;
    @Mock
    private InitializationHistoryRepository historyRepository;
    @Mock
    private OutboxRepository outboxRepository;
    @Mock
    private JdbcTemplate jdbcTemplate;

    private InventoryTransactionHelper helper;

    @BeforeEach
    void setUp() {
        helper = new InventoryTransactionHelper(configRepository, zoneRepository, seatRepository,
                historyRepository, outboxRepository, new ObjectMapper(), jdbcTemplate);
    }

    @Test
    void versionesNoConsecutivasBloqueanYVerificanVentasDeLaMaximaExistente() throws Exception {
        InventoryConfiguration v1 = config(1);
        when(configRepository.findMaxConfigurationVersionByEventId(EVENT_ID)).thenReturn(Optional.of(1));
        when(configRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1)).thenReturn(Optional.of(v1));
        salesExist(false);

        var result = helper.performInitialization(command(3));

        assertEquals("SUCCESS", result.status());
        InOrder order = inOrder(configRepository, jdbcTemplate);
        order.verify(configRepository).findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1);
        order.verify(jdbcTemplate).queryForObject(anyString(), eq(Boolean.class), eq(EVENT_ID), eq(1));
        order.verify(configRepository).save(any(InventoryConfiguration.class));
        verify(configRepository, never()).findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 2);
    }

    @Test
    void siLaMaximaCambiaTrasElBloqueoBloqueaLaNuevaMaxima() throws Exception {
        when(configRepository.findMaxConfigurationVersionByEventId(EVENT_ID))
                .thenReturn(Optional.of(1), Optional.of(2), Optional.of(2));
        when(configRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1)).thenReturn(Optional.of(config(1)));
        when(configRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 2)).thenReturn(Optional.of(config(2)));
        salesExist(false);

        helper.performInitialization(command(3));

        InOrder order = inOrder(configRepository);
        order.verify(configRepository).findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1);
        order.verify(configRepository).findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 2);
        verify(jdbcTemplate).queryForObject(anyString(), eq(Boolean.class), eq(EVENT_ID), eq(2));
    }

    @Test
    void versionObsoletaSeRechazaContraLaMaximaBloqueada() {
        when(configRepository.findMaxConfigurationVersionByEventId(EVENT_ID)).thenReturn(Optional.of(3));
        when(configRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 3)).thenReturn(Optional.of(config(3)));

        ValidationException ex = assertThrows(ValidationException.class, () -> helper.performInitialization(command(2)));

        assertEquals("Existe una versión posterior vigente.", ex.getMessage());
        verify(configRepository, never()).save(any());
    }

    @Test
    void ventasEnLaVersionReemplazadaRechazanLaInicializacion() {
        when(configRepository.findMaxConfigurationVersionByEventId(EVENT_ID)).thenReturn(Optional.of(1));
        when(configRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1)).thenReturn(Optional.of(config(1)));
        salesExist(true);

        ValidationException ex = assertThrows(ValidationException.class, () -> helper.performInitialization(command(3)));

        assertEquals("No se puede cambiar la configuración. Existen ventas de la versión anterior.", ex.getMessage());
        verify(configRepository, never()).save(any());
    }

    @Test
    void sinConfiguracionPreviaNoBloqueaNiVerificaVentas() throws Exception {
        when(configRepository.findMaxConfigurationVersionByEventId(EVENT_ID)).thenReturn(Optional.empty());

        var result = helper.performInitialization(command(1));

        assertEquals("SUCCESS", result.status());
        verify(configRepository, never()).findByEventIdAndConfigurationVersionForUpdate(anyString(), anyInt());
        verifyNoInteractions(jdbcTemplate);
        verify(configRepository).save(any(InventoryConfiguration.class));
    }

    @Test
    void siNoSePuedeBloquearLaMaximaIdentificadaLanzaIllegalStateException() {
        when(configRepository.findMaxConfigurationVersionByEventId(EVENT_ID)).thenReturn(Optional.of(1));
        when(configRepository.findByEventIdAndConfigurationVersionForUpdate(EVENT_ID, 1)).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, () -> helper.performInitialization(command(3)));

        verify(configRepository, never()).save(any());
    }

    @Test
    void persistRejectionGuardaHistorialRejectedYLuegoOutbox() {
        var result = helper.persistRejection(command(3), "OBSOLETE_VERSION", "Existe una versión posterior vigente.");

        assertEquals("REJECTED", result.status());
        assertEquals("OBSOLETE_VERSION", result.reason());
        assertEquals("Existe una versión posterior vigente.", result.message());
        InOrder order = inOrder(historyRepository, outboxRepository);
        var history = org.mockito.ArgumentCaptor.forClass(com.ticketera.ventas.domain.InitializationHistory.class);
        order.verify(historyRepository).save(history.capture());
        var outbox = org.mockito.ArgumentCaptor.forClass(com.ticketera.ventas.domain.Outbox.class);
        order.verify(outboxRepository).save(outbox.capture());
        assertEquals("REJECTED", history.getValue().getStatus());
        assertEquals("OBSOLETE_VERSION", history.getValue().getReason());
        assertTrue(outbox.getValue().getMessagePayload().contains("\"REJECTED\""));
    }

    @Test
    void persistRejectionPropagaElFalloDelOutboxDespuesDeGuardarElHistorial() {
        when(outboxRepository.save(any())).thenThrow(new IllegalStateException("outbox down"));

        assertThrows(IllegalStateException.class,
                () -> helper.persistRejection(command(3), "INVALID_CONFIGURATION", "msg"));

        InOrder order = inOrder(historyRepository, outboxRepository);
        order.verify(historyRepository).save(any());
        order.verify(outboxRepository).save(any());
    }

    private void salesExist(boolean exist) {
        when(jdbcTemplate.queryForObject(anyString(), eq(Boolean.class), any(), any())).thenReturn(exist);
    }

    private InventoryConfiguration config(int version) {
        InventoryConfiguration config = new InventoryConfiguration();
        config.setEventId(EVENT_ID);
        config.setConfigurationVersion(version);
        return config;
    }

    private InitializationCommand command(int version) {
        return new InitializationCommand(EVENT_ID, version, "att-1", "corr-1", 0,
                new InitializationCommand.EventData("Evento", null, "Lugar"),
                List.of(new InitializationCommand.ZoneData("Z1", "1000", "GENERAL", null, 10)));
    }
}
