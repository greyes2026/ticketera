package com.ticketera.ventas.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class EventExistenceVerificationServiceTest {

    private static final String EVENT_ID = "evt-001";
    private static final String EXISTENCE_URL =
            "http://events.test/api/v1/internal/events/" + EVENT_ID + "/existence";

    private EventExistenceVerificationService service;
    private MockRestServiceServer mockServer;

    @BeforeEach
    void setUp() {
        AtomicReference<MockRestServiceServer> serverReference = new AtomicReference<>();
        RestTemplateBuilder builder = new RestTemplateBuilder()
                .additionalCustomizers(restTemplate ->
                        serverReference.set(MockRestServiceServer.bindTo(restTemplate).build()));
        service = new EventExistenceVerificationService(
                builder, new ObjectMapper(), "service-token", "http://events.test");
        mockServer = serverReference.get();
    }

    @Test
    void interpreta404ConCodigoEventNotFoundComoEventoInexistente() {
        expect(HttpStatus.NOT_FOUND,
                "{\"code\":\"EVENT_NOT_FOUND\",\"message\":\"Evento no encontrado.\",\"correlationId\":\"req-1\"}");

        EventExistenceVerificationService.EventExistence result =
                service.verifyEventExists(EVENT_ID);

        assertFalse(result.exists());
        mockServer.verify();
    }

    @Test
    void interpreta404ConOtroCodigoComoFalloTecnico() {
        expect(HttpStatus.NOT_FOUND,
                "{\"code\":\"ROUTE_NOT_FOUND\",\"message\":\"Ruta no encontrada.\",\"correlationId\":\"req-1\"}");

        assertServiceUnavailable(() -> service.verifyEventExists(EVENT_ID));
        mockServer.verify();
    }

    @Test
    void interpreta404ConCuerpoInvalidoComoFalloTecnico() {
        expect(HttpStatus.NOT_FOUND, "not-json");

        assertServiceUnavailable(() -> service.verifyEventExists(EVENT_ID));
        mockServer.verify();
    }

    @Test
    void traduceOtrosErroresHttpAServiceUnavailableSinReintentar() {
        for (HttpStatus status : new HttpStatus[] {
                HttpStatus.UNAUTHORIZED,
                HttpStatus.FORBIDDEN,
                HttpStatus.INTERNAL_SERVER_ERROR,
                HttpStatus.BAD_GATEWAY
        }) {
            mockServer.expect(requestTo(EXISTENCE_URL))
                    .andExpect(method(HttpMethod.GET))
                    .andExpect(header("X-Service-Token", "service-token"))
                    .andRespond(withStatus(status));
        }
        for (int i = 0; i < 4; i++) {
            assertServiceUnavailable(() -> service.verifyEventExists(EVENT_ID));
        }
        mockServer.verify();
    }

    @Test
    void traduceTimeoutYErrorDeConexionAServiceUnavailable() {
        mockServer.expect(requestTo(EXISTENCE_URL))
                .andRespond(withException(new SocketTimeoutException("read timed out")));
        mockServer.expect(requestTo(EXISTENCE_URL))
                .andRespond(withException(new ConnectException("connection refused")));
        assertServiceUnavailable(() -> service.verifyEventExists(EVENT_ID));
        assertServiceUnavailable(() -> service.verifyEventExists(EVENT_ID));
        mockServer.verify();
    }

    @Test
    void acepta200SoloCuandoExisteYElIdentificadorCoincide() {
        expect(HttpStatus.OK, "{\"eventId\":\"evt-001\",\"exists\":true}");

        EventExistenceVerificationService.EventExistence result =
                service.verifyEventExists(EVENT_ID);

        assertTrue(result.exists());
        mockServer.verify();
    }

    @Test
    void rechaza200ConIdentificadorIncorrectoExistenciaFalsaOCuerpoInvalido() {
        for (String body : new String[] {
                "{\"eventId\":\"evt-002\",\"exists\":true}",
                "{\"eventId\":\"evt-001\",\"exists\":false}",
                "{\"eventId\":\"evt-001\",\"exists\":\"true\"}",
                "not-json"
        }) {
            expect(HttpStatus.OK, body);
        }
        for (int i = 0; i < 4; i++) {
            assertServiceUnavailable(() -> service.verifyEventExists(EVENT_ID));
        }
        mockServer.verify();
    }

    private void expect(HttpStatus status, String body) {
        mockServer.expect(requestTo(EXISTENCE_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Service-Token", "service-token"))
                .andRespond(withStatus(status)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body));
    }

    private void assertServiceUnavailable(Runnable operation) {
        EventExistenceVerificationService.EventExistenceVerificationException exception =
                assertThrows(
                        EventExistenceVerificationService.EventExistenceVerificationException.class,
                        operation::run);
        assertEquals("SERVICE_UNAVAILABLE", exception.getCode());
    }
}
