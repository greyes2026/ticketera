package com.ticketera.bitacora.audit;

import com.ticketera.bitacora.support.AbstractIntegrationTest;
import org.apache.catalina.Container;
import org.apache.catalina.Valve;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.valves.StuckThreadDetectionValve;
import org.apache.coyote.AbstractProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.test.annotation.DirtiesContext;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1, etapa 2c.4, punto 1, con la configuración vigente y un servidor Tomcat real (puerto aleatorio): valores
 * efectivos del conector ({@code connectionTimeout}, {@code keepAliveTimeout}, {@code maxThreads},
 * {@code acceptCount}) y ausencia de un límite de procesamiento ({@link StuckThreadDetectionValve}). Bitácora no
 * tiene endpoints con cuerpo, así que el punto 2 (cuerpo lento) solo se prueba en Identidad.
 * {@link TomcatTimeoutsLimitedTest} repite el caso con {@code server.tomcat.connection-timeout} activado solo en la
 * prueba.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"audit.relay.enabled=false", "audit.ack.listener.enabled=false",
                "audit.consumer.enabled=false", "audit.incomplete.enabled=false"})
@DirtiesContext
class TomcatTimeoutsCurrentConfigTest extends AbstractIntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    ServletWebServerApplicationContext context;

    /** Valores esperados: los vigentes (Tomcat y Spring Boot, sin {@code server.tomcat.*} configurado). */
    int expectedConnectionTimeoutMillis() {
        return 60_000;
    }

    String scenario() {
        return "configuración vigente";
    }

    String effectiveValues() {
        return "connectionTimeout 60 s (por defecto de Tomcat, no configurado)";
    }

    @Test
    void puntoUnoValoresEfectivosDelConector() {
        Tomcat tomcat = ((TomcatWebServer) context.getWebServer()).getTomcat();
        Connector connector = tomcat.getConnector();
        AbstractProtocol<?> protocol = (AbstractProtocol<?>) connector.getProtocolHandler();
        List<String> stuckValves = new ArrayList<>();
        collect(tomcat.getEngine(), stuckValves);

        assertThat(connector.getLocalPort()).as("conector del servidor de la prueba").isEqualTo(port);
        assertThat(protocol.getConnectionTimeout()).isEqualTo(expectedConnectionTimeoutMillis());
        assertThat(protocol.getKeepAliveTimeout()).as("sin valor propio, sigue a connectionTimeout")
                .isEqualTo(expectedConnectionTimeoutMillis());
        assertThat(protocol.getMaxThreads()).isEqualTo(200);
        assertThat(protocol.getAcceptCount()).isEqualTo(100);
        assertThat(stuckValves).as("sin límite de procesamiento por solicitud").isEmpty();
        RequestBudgetSupport.report("conector Tomcat, " + scenario(), effectiveValues(),
                "connectionTimeout " + protocol.getConnectionTimeout() + " ms, keepAliveTimeout "
                        + protocol.getKeepAliveTimeout() + " ms, maxThreads " + protocol.getMaxThreads()
                        + ", acceptCount " + protocol.getAcceptCount() + ", " + protocol.getName()
                        + ", StuckThreadDetectionValve: ninguna",
                "valor efectivo verificado; sin límite de procesamiento configurado");
    }

    private static void collect(Container container, List<String> found) {
        for (Valve valve : container.getPipeline().getValves()) {
            if (valve instanceof StuckThreadDetectionValve) {
                found.add(container.getName());
            }
        }
        for (Container child : container.findChildren()) {
            collect(child, found);
        }
    }
}
