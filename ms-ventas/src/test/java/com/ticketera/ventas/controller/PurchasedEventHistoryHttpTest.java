package com.ticketera.ventas.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.ventas.config.SecurityConfig;
import com.ticketera.ventas.dto.PurchaseResponse;
import com.ticketera.ventas.dto.SalesCloseResponse;
import com.ticketera.ventas.persistence.IdempotencyKeyRepository;
import com.ticketera.ventas.security.JwtAuthenticationFilter;
import com.ticketera.ventas.security.ServiceTokenValidator;
import com.ticketera.ventas.service.PurchaseService;
import com.ticketera.ventas.service.PurchasedEventHistoryService;
import com.ticketera.ventas.service.SalesCloseService;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.FilterChainProxy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = PurchasedEventHistoryHttpTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "service.token=test-service-token")
class PurchasedEventHistoryHttpTest {
    private static final String HISTORY = "/api/v1/internal/clients/client-1/purchased-events";
    private static final KeyPair KEYS = generateKeys();

    @Autowired private TestRestTemplate http;
    @Autowired private ObjectMapper mapper;
    @Autowired private FilterChainProxy securityChain;
    @MockBean private PurchasedEventHistoryService history;
    @MockBean private PurchaseService purchases;
    @MockBean private SalesCloseService salesClose;
    @MockBean private IdempotencyKeyRepository idempotencyKeys;

    @Test
    void respondeHistorialConLimitePredeterminadoYLimitesExplicitos() throws Exception {
        when(history.findEventIds(eq("client-1"), anyInt())).thenReturn(List.of("evt-2", "evt-1"));
        ResponseEntity<String> response = get(HISTORY, "test-service-token", null);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = mapper.readTree(response.getBody());
        assertEquals(1, body.size());
        assertEquals(List.of("evt-2", "evt-1"), mapper.convertValue(body.get("eventIds"),
                mapper.getTypeFactory().constructCollectionType(List.class, String.class)));
        verify(history).findEventIds("client-1", 5);

        assertEquals(HttpStatus.OK, get(HISTORY + "?maxEvents=1", "test-service-token", null).getStatusCode());
        assertEquals(HttpStatus.OK, get(HISTORY + "?maxEvents=20", "test-service-token", null).getStatusCode());
        verify(history).findEventIds("client-1", 1);
        verify(history).findEventIds("client-1", 20);
    }

    @Test
    void respondeVacioYRechazaParametrosInvalidosSinCorregirlos() throws Exception {
        when(history.findEventIds("client-1", 5)).thenReturn(List.of());
        ResponseEntity<String> response = get(HISTORY, "test-service-token", null);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(mapper.readTree(response.getBody()).get("eventIds").isEmpty());

        for (String value : List.of("0", "-1", "21", "abc", "")) {
            assertEquals(HttpStatus.BAD_REQUEST,
                    get(HISTORY + "?maxEvents=" + value, "test-service-token", null).getStatusCode());
        }
        verify(history, times(1)).findEventIds(anyString(), anyInt());
    }

    @Test
    void errorInesperadoResponde500() {
        when(history.findEventIds("client-1", 5)).thenThrow(new IllegalStateException("test failure"));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR,
                get(HISTORY, "test-service-token", null).getStatusCode());
    }

    @Test
    void exigeTokenDeServicioInclusoConJwtValidoYNoExponeToken() {
        String jwt = jwt("CLIENTE");
        for (String token : new String[]{null, "", "wrong"}) {
            ResponseEntity<String> response = get(HISTORY, token, jwt);
            assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
            assertFalse(response.getBody() != null && response.getBody().contains("test-service-token"));
        }
        when(history.findEventIds("client-1", 5)).thenReturn(List.of());
        assertEquals(HttpStatus.OK, get(HISTORY, "test-service-token", null).getStatusCode());
        assertFalse(new ServiceTokenValidator("").isValid("anything"));
    }

    @Test
    void filtroJwtMantieneSuAlcanceYOmiteHistorial() throws Exception {
        JwtAuthenticationFilter filter = securityChain.getFilters(HISTORY).stream()
                .filter(JwtAuthenticationFilter.class::isInstance)
                .map(JwtAuthenticationFilter.class::cast).findFirst().orElseThrow();
        assertNull(authenticationAfterFilter(filter, "GET", HISTORY));
        assertNotNull(authenticationAfterFilter(filter, "POST", "/api/v1/purchases"));
        assertNotNull(authenticationAfterFilter(filter, "POST", "/api/v1/internal/events/event-1/sales-close"));
        assertNull(authenticationAfterFilter(filter, "GET", "/api/v1/unrelated"));
    }

    @Test
    void conservaSeguridadYComportamientoDeCompraCierreYDenegacion() {
        String clientJwt = jwt("CLIENTE");
        String ownerJwt = jwt("EVENT_OWNER");
        when(purchases.processPurchase(eq("client-1"), eq("key"), any(), anyString()))
                .thenReturn(new PurchaseResponse("purchase", "2026-01-01", "1", List.of()));
        when(salesClose.closeSales("event-1", 1))
                .thenReturn(new SalesCloseResponse("event-1", 1, "CLOSED"));

        assertEquals(HttpStatus.UNAUTHORIZED, post("/api/v1/purchases", null, null, null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, post("/api/v1/purchases", null, ownerJwt, "key").getStatusCode());
        assertEquals(HttpStatus.CREATED, post("/api/v1/purchases", null, clientJwt, "key").getStatusCode());
        String close = "/api/v1/internal/events/event-1/sales-close";
        assertEquals(HttpStatus.UNAUTHORIZED, post(close, "test-service-token", null, null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, post(close, "test-service-token", clientJwt, null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, post(close, null, ownerJwt, null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, post(close, "wrong", ownerJwt, null).getStatusCode());
        assertEquals(HttpStatus.OK, post(close, "test-service-token", ownerJwt, null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED,
                get("/api/v1/unrelated", "test-service-token", ownerJwt).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, post(HISTORY, "test-service-token", null, null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, get("/error", "test-service-token", null).getStatusCode());
    }

    private Authentication authenticationAfterFilter(JwtAuthenticationFilter filter, String method, String path)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + jwt("CLIENTE"));
        AtomicReference<Authentication> result = new AtomicReference<>();
        try {
            filter.doFilter(request, new MockHttpServletResponse(),
                    (req, res) -> result.set(SecurityContextHolder.getContext().getAuthentication()));
            return result.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private ResponseEntity<String> get(String path, String serviceToken, String jwt) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(serviceToken, jwt)), String.class);
    }

    private ResponseEntity<String> post(String path, String serviceToken, String jwt, String key) {
        HttpHeaders headers = headers(serviceToken, jwt);
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (key != null) headers.set("Idempotency-Key", key);
        return http.exchange(path, HttpMethod.POST,
                new HttpEntity<>(Map.of("eventId", "event-1", "configurationVersion", 1), headers), String.class);
    }

    private HttpHeaders headers(String serviceToken, String jwt) {
        HttpHeaders headers = new HttpHeaders();
        if (serviceToken != null) headers.set("X-Service-Token", serviceToken);
        if (jwt != null) headers.setBearerAuth(jwt);
        return headers;
    }

    private static String jwt(String role) {
        return Jwts.builder().subject("client-1").expiration(Date.from(Instant.now().plusSeconds(300)))
                .claim("roles", List.of(role)).signWith(KEYS.getPrivate(), Jwts.SIG.RS256).compact();
    }

    private static KeyPair generateKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class, RabbitAutoConfiguration.class})
    @Import({SecurityConfig.class, ServiceTokenValidator.class,
            PurchasedEventHistoryController.class, PurchasesController.class})
    static class App {
        @Bean PublicKey jwtPublicKey() {
            return KEYS.getPublic();
        }
    }
}
