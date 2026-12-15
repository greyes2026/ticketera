package com.ticketera.recomendaciones.config;

import com.ticketera.recomendaciones.events.EventCatalogClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
public class EventCatalogConfig {
    @Bean
    EventCatalogClient eventCatalogClient(RestClient eventsRestClient,
            @Value("${recommendations.catalog.page-size:20}") int pageSize) {
        return new EventCatalogClient(eventsRestClient, pageSize);
    }
}
