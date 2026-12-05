package com.ticketera.eventos.client;

import com.ticketera.eventos.dto.SalesCloseResponse;
import com.ticketera.eventos.exception.SalesCloseException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@ExtendWith(MockitoExtension.class)
class SalesCloseClientTest {

    private MockRestServiceServer mockServer;
    private SalesCloseClient client;
    private RestClient restClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        this.restClient = builder.build();
        this.client = new SalesCloseClient(
                restClient,
                "http://localhost:8081",
                "test-service-token");
    }

    @Test
    void testCloseSuccess() {
        String eventId = "evt-001";
        int version = 1;
        String responseJson = "{\"status\":\"CLOSED\",\"eventId\":\"evt-001\",\"configurationVersion\":1}";

        mockServer.expect(requestTo("http://localhost:8081/api/v1/internal/events/evt-001/sales-close"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-jwt-token"))
                .andExpect(header("X-Service-Token", "test-service-token"))
                .andRespond(withSuccess(responseJson, MediaType.APPLICATION_JSON));

        SalesCloseResponse response = client.close(eventId, version, "Bearer test-jwt-token");

        assertEquals("CLOSED", response.status());
        assertEquals("evt-001", response.eventId());
        assertEquals(1, response.configurationVersion());
        mockServer.verify();
    }

    @Test
    void testCloseMissingAuthorizationHeader() {
        String eventId = "evt-001";
        int version = 1;

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                client.close(eventId, version, null));

        assertEquals("SALES_CLOSE_UNCONFIRMED", exception.getCode());
        assertTrue(exception.getMessage().contains("Authorization header ausente"));
        mockServer.verify();
    }

    @Test
    void testCloseEmptyAuthorizationHeader() {
        String eventId = "evt-001";
        int version = 1;

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                client.close(eventId, version, ""));

        assertEquals("SALES_CLOSE_UNCONFIRMED", exception.getCode());
        assertTrue(exception.getMessage().contains("Authorization header ausente"));
        mockServer.verify();
    }

    @Test
    void testClose409ExistingSales() {
        String eventId = "evt-002";
        int version = 1;
        String responseJson = "{\"error\":\"EXISTING_SALES\"}";

        mockServer.expect(requestTo("http://localhost:8081/api/v1/internal/events/evt-002/sales-close"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(org.springframework.http.HttpStatus.CONFLICT)
                        .body(responseJson)
                        .contentType(MediaType.APPLICATION_JSON));

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                client.close(eventId, version, "Bearer test-jwt-token"));

        assertEquals("EVENT_HAS_SALES", exception.getCode());
        mockServer.verify();
    }

    @Test
    void testClose409ConfigurationVersionMismatch() {
        String eventId = "evt-003";
        int version = 1;
        String responseJson = "{\"error\":\"CONFIGURATION_VERSION_MISMATCH\"}";

        mockServer.expect(requestTo("http://localhost:8081/api/v1/internal/events/evt-003/sales-close"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(org.springframework.http.HttpStatus.CONFLICT)
                        .body(responseJson)
                        .contentType(MediaType.APPLICATION_JSON));

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                client.close(eventId, version, "Bearer test-jwt-token"));

        assertEquals("EVENT_CONFIGURATION_CONFLICT", exception.getCode());
        mockServer.verify();
    }

    @Test
    void testClose404NotFound() {
        String eventId = "evt-004";
        int version = 1;

        mockServer.expect(requestTo("http://localhost:8081/api/v1/internal/events/evt-004/sales-close"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(org.springframework.http.HttpStatus.NOT_FOUND));

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                client.close(eventId, version, "Bearer test-jwt-token"));

        assertEquals("EVENT_SALES_NOT_FOUND", exception.getCode());
        mockServer.verify();
    }

    @Test
    void testClose503ServiceUnavailable() {
        String eventId = "evt-005";
        int version = 1;

        mockServer.expect(requestTo("http://localhost:8081/api/v1/internal/events/evt-005/sales-close"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                client.close(eventId, version, "Bearer test-jwt-token"));

        assertEquals("SALES_CLOSE_UNCONFIRMED", exception.getCode());
        mockServer.verify();
    }

    @Test
    void testClose500ServerError() {
        String eventId = "evt-006";
        int version = 1;

        mockServer.expect(requestTo("http://localhost:8081/api/v1/internal/events/evt-006/sales-close"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR));

        SalesCloseException exception = assertThrows(SalesCloseException.class, () ->
                client.close(eventId, version, "Bearer test-jwt-token"));

        assertEquals("SALES_CLOSE_UNCONFIRMED", exception.getCode());
        mockServer.verify();
    }
}

