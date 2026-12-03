package com.ticketera.bitacora.support;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;

/** Base de las pruebas de integración de Bitácora: un único PostgreSQL (Testcontainers) compartido. */
// El retransmisor de la outbox y el listener de ACK (4.2) quedan apagados por defecto en las pruebas, para que no
// publiquen ni consuman en segundo plano; las pruebas de replicación los activan con @TestPropertySource.
@SpringBootTest(properties = {"audit.relay.enabled=false", "audit.ack.listener.enabled=false"})
@AutoConfigureMockMvc
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }
}
