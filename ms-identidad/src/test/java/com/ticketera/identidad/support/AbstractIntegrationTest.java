package com.ticketera.identidad.support;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * Base de las pruebas de integración: un único PostgreSQL (Testcontainers) compartido
 * por todas las clases y un par de claves RSA generado en memoria para firmar y validar JWT.
 * Ninguna clave privada se guarda en el repositorio.
 */
// El retransmisor de la outbox y el listener de ACK (4.2) quedan apagados por defecto en las pruebas, para que no
// publiquen ni consuman en segundo plano; las pruebas de replicación los activan con @TestPropertySource.
@SpringBootTest(properties = {"audit.relay.enabled=false", "audit.ack.listener.enabled=false"})
@AutoConfigureMockMvc
// Desde la 1.4 Identidad no inicia sin Administrador ni variables INITIAL_ADMIN_* para aprovisionarlo.
@ContextConfiguration(initializers = TestEnvironmentVariables.class)
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    protected static final KeyPair JWT_KEY_PAIR = generateRsaKeyPair();

    /** Administrador inicial del contexto compartido; la contraseña se genera en memoria. */
    static final String TEST_ADMIN_EMAIL = "admin-inicial-pruebas@example.test";
    static final String TEST_ADMIN_PASSWORD = "Pruebas-" + java.util.UUID.randomUUID();

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        registry.add("jwt.private-key", () -> toPkcs8Pem(JWT_KEY_PAIR));
        registry.add("jwt.public-key", () -> toX509Pem(JWT_KEY_PAIR));
    }

    protected static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static String toPkcs8Pem(KeyPair keyPair) {
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes())
                .encodeToString(keyPair.getPrivate().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + base64 + "\n-----END PRIVATE KEY-----\n";
    }

    static String toX509Pem(KeyPair keyPair) {
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes())
                .encodeToString(keyPair.getPublic().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n";
    }
}
