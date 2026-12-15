package com.ticketera.recomendaciones.sales;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SalesHistorySettingsTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(TestConfiguration.class);

    @Test
    void cargaValoresIniciales() {
        contextRunner.run(context -> {
            SalesHistorySettings settings = context.getBean(SalesHistorySettings.class);
            assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
            assertThat(settings.readTimeout()).isEqualTo(Duration.ofSeconds(5));
            assertThat(settings.maxEvents()).isEqualTo(5);
        });
    }

    @Test
    void permiteConfigurarPropiedadesIndependientemente() {
        contextRunner.withPropertyValues(
                "recommendations.http.sales.connect-timeout=2s",
                "recommendations.http.sales.read-timeout=3s",
                "recommendations.sales.max-events=20").run(context -> {
                    SalesHistorySettings settings = context.getBean(SalesHistorySettings.class);
                    assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(settings.readTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(settings.maxEvents()).isEqualTo(20);
                });
    }

    @Test
    void cargaVariablesDeEntorno() {
        contextRunner.withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("sales-test-env", Map.of(
                        "RECOMMENDATIONS_HTTP_SALES_CONNECT_TIMEOUT", "7s",
                        "RECOMMENDATIONS_HTTP_SALES_READ_TIMEOUT", "8s",
                        "RECOMMENDATIONS_SALES_MAX_EVENTS", "9"))))
                .run(context -> {
                    SalesHistorySettings settings = context.getBean(SalesHistorySettings.class);
                    assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(settings.readTimeout()).isEqualTo(Duration.ofSeconds(8));
                    assertThat(settings.maxEvents()).isEqualTo(9);
                });
    }

    @Test
    void rechazaLimitesYTimeoutsInvalidos() {
        for (String property : new String[] {
                "recommendations.sales.max-events=0",
                "recommendations.sales.max-events=21",
                "recommendations.http.sales.connect-timeout=0s",
                "recommendations.http.sales.read-timeout=-1s"
        }) {
            contextRunner.withPropertyValues(property)
                    .run(context -> assertThat(context).hasFailed());
        }
        contextRunner.withPropertyValues("recommendations.sales.max-events=1")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @Import(SalesHistorySettings.class)
    static class TestConfiguration {
    }
}
