package com.ticketera.bitacora.audit;

import org.springframework.test.context.TestPropertySource;

/**
 * B1, etapa 2c.4, punto 1, con {@code server.tomcat.connection-timeout=2s} activado solo en esta prueba. Repite el
 * caso de {@link TomcatTimeoutsCurrentConfigTest} con ese valor esperado.
 */
@TestPropertySource(properties = "server.tomcat.connection-timeout=2s")
class TomcatTimeoutsLimitedTest extends TomcatTimeoutsCurrentConfigTest {

    @Override
    int expectedConnectionTimeoutMillis() {
        return 2_000;
    }

    @Override
    String scenario() {
        return "límite de prueba";
    }

    @Override
    String effectiveValues() {
        return "server.tomcat.connection-timeout 2 s (solo en la prueba)";
    }
}
