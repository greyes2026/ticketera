package com.ticketera.recomendaciones.config;

import com.ticketera.recomendaciones.events.EventCategoriesClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class EventCategoriesConfig {
    @Bean
    MeterRegistry meterRegistry() {
        return new SimpleMeterRegistry();
    }

    @Bean
    RestClient eventsRestClient(
            @Value("${recommendations.http.events.base-url:}") String baseUrl,
            @Value("${recommendations.http.events.connect-timeout:5s}") String connectTimeout,
            @Value("${recommendations.http.events.read-timeout:5s}") String readTimeout) {
        Duration connect = DurationStyle.detectAndParse(connectTimeout);
        Duration read = DurationStyle.detectAndParse(readTimeout);
        if (connect.toMillis() < 1 || read.toMillis() < 1) {
            throw new IllegalArgumentException("Los timeouts de Eventos deben ser de al menos 1 ms");
        }
        return InternalHttpClientFactory.create(InternalHttpClientFactory.baseUrl(baseUrl, "Eventos"), connect, read);
    }

    @Bean
    EventCategoriesClient eventCategoriesClient(RestClient eventsRestClient,
            @Value("${service.token:}") String serviceToken, MeterRegistry registry) {
        return new EventCategoriesClient(eventsRestClient, serviceToken, registry);
    }
}
