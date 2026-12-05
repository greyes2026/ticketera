package com.ticketera.identidad.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1, etapa 2c.4, puntos 1 y 2, con {@code server.tomcat.connection-timeout=2s} activado solo en esta prueba. Repite
 * los casos de {@link TomcatTimeoutsCurrentConfigTest} y agrega el punto 2b: un cliente que envía un byte del cuerpo
 * antes de cada vencimiento mantiene abierta la ventana entre INICIADA y CIERRE durante toda la observación (tres
 * veces el límite); al cortar, la prueba informa que seguía esperando, sin presentarlo como límite del servicio.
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

    @Override
    String classification() {
        return "límite configurado solo en prueba y verificado, por inactividad de lectura";
    }

    @Test
    @Timeout(60)
    void puntoDosBUnGoteoAntesDeCadaVencimientoMantieneAbiertaLaVentana() throws Exception {
        long limit = expectedConnectionTimeoutMillis();
        long interval = limit / 2;
        long observation = 3 * limit;
        try (SlowHttpClient client = new SlowHttpClient(port)) {
            client.sendHeaders("POST", PATH, 10_000);
            client.send("{");
            long start = System.nanoTime();
            Seen started = await(AuditEvents.STARTED, Duration.ofSeconds(10));
            int bytes = 1;
            while (System.nanoTime() - start < Duration.ofMillis(observation).toNanos()) {
                Thread.sleep(interval);
                client.send(" ");
                bytes++;
                assertThat(find(AuditEvents.CLOSED)).as("la ventana sigue abierta").isEmpty();
            }
            long openMillis = millis(System.nanoTime() - start);

            long cut = System.nanoTime();
            client.close();
            Seen closed = await(AuditEvents.CLOSED, Duration.ofSeconds(10));
            long afterCut = millis(closed.seenNanos() - cut);

            assertThat(openMillis).as("la ventana superó el límite de inactividad").isGreaterThan(2 * limit);
            assertThat(closed.correlationId()).isEqualTo(started.correlationId());
            RequestBudgetSupport.report("goteo de un byte cada " + interval + " ms en " + PATH + ", "
                            + scenario(), effectiveValues(),
                    "seguía esperando al cortar a los " + openMillis + " ms (" + bytes + " bytes enviados, sin "
                            + "CIERRE); tras cerrar el cliente, CIERRE a los " + afterCut + " ms (httpStatus "
                            + closed.event().get("httpStatus").asInt() + ", durationMs "
                            + closed.event().get("durationMs").asLong() + ")",
                    "sin cota demostrada: el límite es de inactividad, no total");
        }
    }
}
