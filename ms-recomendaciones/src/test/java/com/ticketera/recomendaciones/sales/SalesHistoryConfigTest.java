package com.ticketera.recomendaciones.sales;

import com.ticketera.recomendaciones.config.SalesHistoryConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class SalesHistoryConfigTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(TestConfiguration.class);

    @Test
    void creaBeanConPropiedadesConfiguradas() {
        runner.withPropertyValues("RECOMMENDATIONS_HTTP_SALES_BASE_URL=http://localhost:8083",
                "SERVICE_TOKEN=token-de-prueba")
                .run(context -> assertThat(context).hasSingleBean(SalesHistoryClient.class));
    }

    @Test
    void rechazaConfiguracionAusenteOInvalida() {
        for (String url : new String[] {"", "ruta-relativa", "ftp://localhost", "http://usuario@localhost"}) {
            runner.withPropertyValues("recommendations.http.sales.base-url=" + url, "service.token=token")
                    .run(context -> assertThat(context).hasFailed());
        }
        runner.withPropertyValues("recommendations.http.sales.base-url=http://localhost:8083", "service.token=")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @Import({SalesHistoryConfig.class, SalesHistorySettings.class})
    static class TestConfiguration {
    }
}
