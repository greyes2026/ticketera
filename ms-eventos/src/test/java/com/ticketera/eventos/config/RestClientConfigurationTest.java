package com.ticketera.eventos.config;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RestClientConfigurationTest {

    @Test
    void configuredTimeoutAppliesToConnectAndRead() {
        RestClient.Builder builder = mock(RestClient.Builder.class);
        RestClient expectedClient = mock(RestClient.class);
        when(builder.requestFactory(any(ClientHttpRequestFactory.class))).thenReturn(builder);
        when(builder.build()).thenReturn(expectedClient);

        RestClient client = new RestClientConfiguration()
                .restClient(builder, Duration.ofMillis(1250));

        assertSame(expectedClient, client);
        ArgumentCaptor<ClientHttpRequestFactory> factoryCaptor =
                ArgumentCaptor.forClass(ClientHttpRequestFactory.class);
        verify(builder).requestFactory(factoryCaptor.capture());
        SimpleClientHttpRequestFactory factory = assertInstanceOf(
                SimpleClientHttpRequestFactory.class, factoryCaptor.getValue());
        assertEquals(1250, ReflectionTestUtils.getField(factory, "connectTimeout"));
        assertEquals(1250, ReflectionTestUtils.getField(factory, "readTimeout"));
    }
}
