package com.ticketera.bitacora.audit;

import com.ticketera.bitacora.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Tarea 4.4: con el aviso activado, la revisión periódica informa una solicitud incompleta una sola vez. El contexto
 * se cierra al terminar para que la revisión periódica no siga corriendo durante las demás clases de prueba.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {"audit.incomplete.enabled=true", "audit.incomplete.check-interval=200ms"})
@DirtiesContext
class IncompleteRequestSchedulingTest extends AbstractIntegrationTest {

    @Autowired
    private IncompleteRequestFinder finder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void laRevisionPeriodicaInformaUnaSolaVez(CapturedOutput output) {
        String correlationId = UUID.randomUUID().toString();
        jdbcTemplate.update("INSERT INTO audit_logs (correlation_id, event_type, service, occurred_at, method, path) "
                        + "VALUES (?, 'INICIADA', 'identity', ?, 'GET', '/api/v1/users')", correlationId,
                Timestamp.from(finder.databaseNow().minus(finder.threshold()).minusMinutes(1).toInstant()));
        String detail = "solicitud incompleta (correlationId=" + correlationId + ",";

        await().atMost(Duration.ofSeconds(10)).until(() -> output.getAll().contains(detail));
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3))
                .until(() -> occurrences(output.getAll(), detail) == 1);
    }

    private static int occurrences(String text, String fragment) {
        return text.split(Pattern.quote(fragment), -1).length - 1;
    }
}
