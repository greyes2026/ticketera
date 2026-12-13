package com.ticketera.bitacora.support;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * Base de las pruebas de integración de Bitácora: un único PostgreSQL (Testcontainers) compartido y un par de
 * claves RSA generado en memoria para firmar y validar JWT (Bitácora no inicia sin {@code JWT_PUBLIC_KEY}).
 * Ninguna clave privada se guarda en el repositorio.
 */
// El retransmisor de la outbox, el listener de ACK (4.2), el consumidor central (4.3) y el aviso periódico de
// solicitudes incompletas (4.4) quedan apagados por defecto en las pruebas, para que no publiquen, consuman ni
// revisen en segundo plano; las pruebas que los necesitan los activan con @TestPropertySource.
@SpringBootTest(properties = {"audit.relay.enabled=false", "audit.ack.listener.enabled=false",
        "audit.consumer.enabled=false", "audit.incomplete.enabled=false"})
@AutoConfigureMockMvc
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    protected static final KeyPair JWT_KEY_PAIR = generateRsaKeyPair();

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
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

    static String toX509Pem(KeyPair keyPair) {
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes())
                .encodeToString(keyPair.getPublic().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n";
    }
}
