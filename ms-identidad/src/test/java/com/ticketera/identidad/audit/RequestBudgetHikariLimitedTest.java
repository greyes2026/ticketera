package com.ticketera.identidad.audit;

import org.springframework.test.context.TestPropertySource;

/**
 * B1, etapa 2c.1, límite activado solo en esta prueba: {@code spring.datasource.hikari.connection-timeout=1000}.
 * No cambia la configuración de producción.
 */
@TestPropertySource(properties = "spring.datasource.hikari.connection-timeout=1000")
class RequestBudgetHikariLimitedTest extends AbstractRequestBudgetHikariTest {

    @Override
    long expectedAcquisitionMillis() {
        return 1_000;
    }

    @Override
    String scenario() {
        return "Hikari agotado, límite de prueba";
    }

    @Override
    String effectiveValue() {
        return "connectionTimeout 1 s (solo en la prueba)";
    }

    @Override
    String classification() {
        return "límite configurado solo en prueba y verificado";
    }
}
