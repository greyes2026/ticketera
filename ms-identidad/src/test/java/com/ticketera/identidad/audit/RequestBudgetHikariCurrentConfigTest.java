package com.ticketera.identidad.audit;

/**
 * B1, etapa 2c.1, configuración vigente: sin {@code spring.datasource.hikari.connection-timeout}, rige el valor por
 * defecto de Hikari (30 s). Se verifica ese valor por defecto; no está configurado en {@code application.yml}.
 */
class RequestBudgetHikariCurrentConfigTest extends AbstractRequestBudgetHikariTest {

    @Override
    long expectedAcquisitionMillis() {
        return 30_000;
    }

    @Override
    String scenario() {
        return "Hikari agotado, configuración vigente";
    }

    @Override
    String effectiveValue() {
        return "connectionTimeout 30 s (por defecto de Hikari, no configurado)";
    }

    @Override
    String classification() {
        return "límite por defecto verificado (no configurado)";
    }
}
