package com.ticketera.eventos.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class RestClientConfiguration {

    @Bean
    public RestClient restClient(
            RestClient.Builder builder,
            @Value("${events.sales-close.timeout:5s}") Duration salesCloseTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(salesCloseTimeout);
        factory.setReadTimeout(salesCloseTimeout);

        return builder
                .requestFactory(factory)
                .build();
    }
}

