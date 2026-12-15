package com.ticketera.ventas.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.domain.IdempotencyKey;
import com.ticketera.ventas.dto.ErrorResponse;
import com.ticketera.ventas.dto.PurchaseRequest;
import com.ticketera.ventas.persistence.IdempotencyKeyRepository;
import com.ticketera.ventas.security.ServiceTokenValidator;
import com.ticketera.ventas.service.PurchaseService;
import com.ticketera.ventas.service.SalesCloseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PurchasesControllerTest {

    @Mock
    private PurchaseService purchaseService;
    @Mock
    private SalesCloseService salesCloseService;
    @Mock
    private IdempotencyKeyRepository idempotencyKeyRepository;

    private PurchasesController controller;
    private PurchaseRequest request;
    private UsernamePasswordAuthenticationToken authentication;

    @BeforeEach
    void setUp() {
        controller = new PurchasesController(
                purchaseService, salesCloseService, idempotencyKeyRepository,
                new ServiceTokenValidator("service-token"));
        request = new PurchaseRequest();
        request.setEventId("evt-001");
        authentication = new UsernamePasswordAuthenticationToken(
                "client-001", "credentials", List.of());
    }

    @Test
    void traduceFalloTecnicoDirectoA503() {
        when(purchaseService.processPurchase(
                eq("client-001"), eq("purchase-key"), eq(request), eq("corr-1")))
                .thenThrow(new PurchaseService.PurchaseException(
                        "SERVICE_UNAVAILABLE", "No se pudo verificar la existencia del evento."));

        ResponseEntity<?> response = controller.createPurchase(
                request, authentication, "purchase-key", "corr-1");

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("SERVICE_UNAVAILABLE", ((ErrorResponse) response.getBody()).getCode());
    }

    @Test
    void pollingResponde503CuandoLaReservaFueLiberadaYSolicitudNoReiniciaLaCompra() {
        when(purchaseService.processPurchase(
                eq("client-001"), eq("purchase-key"), eq(request), eq("corr-1")))
                .thenReturn(null);
        when(idempotencyKeyRepository.findByClientIdAndKey("client-001", "purchase-key"))
                .thenReturn(Optional.empty());

        ResponseEntity<?> response = controller.createPurchase(
                request, authentication, "purchase-key", "corr-1");

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("5", response.getHeaders().getFirst("Retry-After"));
        assertEquals("SERVICE_UNAVAILABLE", ((ErrorResponse) response.getBody()).getCode());
        verify(purchaseService, times(1)).processPurchase(
                "client-001", "purchase-key", request, "corr-1");
    }

    @Test
    void pollingResponde503SiLaReservaDesapareceDespuesDeVerProcessing() {
        IdempotencyKey processing = key("PROCESSING", null);
        when(purchaseService.processPurchase(
                eq("client-001"), eq("purchase-key"), eq(request), eq("corr-1")))
                .thenReturn(null);
        when(idempotencyKeyRepository.findByClientIdAndKey("client-001", "purchase-key"))
                .thenReturn(Optional.of(processing), Optional.empty());

        ResponseEntity<?> response = controller.createPurchase(
                request, authentication, "purchase-key", "corr-1");

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertNotEquals(HttpStatus.ACCEPTED, response.getStatusCode());
        assertEquals("5", response.getHeaders().getFirst("Retry-After"));
        assertEquals("SERVICE_UNAVAILABLE", ((ErrorResponse) response.getBody()).getCode());
        verify(idempotencyKeyRepository, times(2))
                .findByClientIdAndKey("client-001", "purchase-key");
        verify(purchaseService, times(1)).processPurchase(
                "client-001", "purchase-key", request, "corr-1");
    }

    @Test
    void pollingEsperaMientrasProcessingYMapeaResultadoTerminal503() throws Exception {
        IdempotencyKey processing = key("PROCESSING", null);
        IdempotencyKey terminal = key("SERVICE_UNAVAILABLE",
                new ObjectMapper().writeValueAsString(new ErrorResponse(
                        "SERVICE_UNAVAILABLE", "Fallo remoto", "")));
        when(purchaseService.processPurchase(
                eq("client-001"), eq("purchase-key"), eq(request), eq("corr-1")))
                .thenReturn(null);
        when(idempotencyKeyRepository.findByClientIdAndKey("client-001", "purchase-key"))
                .thenReturn(Optional.of(processing), Optional.of(terminal));

        ResponseEntity<?> response = controller.createPurchase(
                request, authentication, "purchase-key", "corr-1");

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("SERVICE_UNAVAILABLE", ((ErrorResponse) response.getBody()).getCode());
        verify(purchaseService, times(1)).processPurchase(
                "client-001", "purchase-key", request, "corr-1");
    }

    private IdempotencyKey key(String status, String content) {
        IdempotencyKey key = new IdempotencyKey();
        key.setClientId("client-001");
        key.setKey("purchase-key");
        key.setRequestContent("{}");
        key.setResponseStatus(status);
        key.setResponseContent(content);
        return key;
    }
}
