package com.ticketera.recomendaciones.config;

import com.ticketera.recomendaciones.sales.SalesHistoryClient;
import com.ticketera.recomendaciones.sales.SalesHistorySettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SalesHistoryConfig {
    @Bean
    SalesHistoryClient salesHistoryClient(
            @Value("${recommendations.http.sales.base-url:}") String baseUrl,
            @Value("${service.token:}") String serviceToken,
            SalesHistorySettings settings) {
        return new SalesHistoryClient(InternalHttpClientFactory.baseUrl(baseUrl, "Ventas"), serviceToken, settings);
    }
}
