package com.ticketera.bitacora.audit;

import com.ticketera.bitacora.audit.IncompleteRequestFinder.IncompleteRequest;
import com.ticketera.bitacora.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.regex.Pattern;

import static com.ticketera.bitacora.audit.IncompleteRequestFinderTest.NOW;
import static com.ticketera.bitacora.audit.IncompleteRequestFinderTest.closed;
import static com.ticketera.bitacora.audit.IncompleteRequestFinderTest.started;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tarea 4.4: aviso de solicitudes incompletas, una sola vez por solicitud. Cada caso usa un informante nuevo (sin
 * revisión anterior) y le pasa instantes fijos.
 */
@ExtendWith(OutputCaptureExtension.class)
class IncompleteRequestReporterTest extends AbstractIntegrationTest {

    private static final String DETAIL = "Auditoría: solicitud incompleta (correlationId=";

    @Autowired
    private IncompleteRequestFinder finder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private IncompleteRequestReporter reporter;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM audit_logs");
        reporter = new IncompleteRequestReporter(finder);
    }

    @Test
    void laPrimeraRevisionInformaLasExistentesYLaSiguienteNoRepite(CapturedOutput output) {
        started(jdbcTemplate, "INCOMPLETA", "identity", NOW.minusMinutes(5).minusSeconds(1), NOW.minusMinutes(5));
        started(jdbcTemplate, "COMPLETA", "identity", NOW.minusMinutes(10), NOW.minusMinutes(10));
        closed(jdbcTemplate, "COMPLETA", "identity", NOW.minusMinutes(10), NOW.minusMinutes(10));
        started(jdbcTemplate, "RECIENTE", "identity", NOW.minusMinutes(1), NOW.minusMinutes(1));

        assertThat(reporter.report(NOW)).extracting(IncompleteRequest::correlationId).containsExactly("INCOMPLETA");
        assertThat(output.getAll())
                .contains("Auditoría: 1 solicitud(es) incompleta(s) nueva(s): INICIADA sin CIERRE después de PT5M. "
                        + "No implica que la operación haya fallado.")
                .contains(DETAIL + "INCOMPLETA, service=identity, method=GET, path=/api/v1/users, "
                        + "occurredAt=2026-12-20T11:54:59-03:00).")
                .doesNotContain("correlationId=COMPLETA,", "correlationId=RECIENTE,");

        assertThat(reporter.report(NOW.plusMinutes(1))).isEmpty();
        assertThat(occurrences(output.getAll(), DETAIL + "INCOMPLETA,")).as("sin repetir").isEqualTo(1);
    }

    @Test
    void laQueSuperaElUmbralEntreRevisionesSeInformaUnaSolaVez(CapturedOutput output) {
        assertThat(reporter.report(NOW)).isEmpty();
        started(jdbcTemplate, "CRUZA", "events", NOW.minusMinutes(4), NOW.minusMinutes(4));

        assertThat(reporter.report(NOW.plusMinutes(2))).extracting(IncompleteRequest::correlationId)
                .containsExactly("CRUZA");
        assertThat(reporter.report(NOW.plusMinutes(3))).isEmpty();
        assertThat(occurrences(output.getAll(), DETAIL + "CRUZA,")).isEqualTo(1);
    }

    @Test
    void unInicioAntiguoQueLlegaDespuesDeLaRevisionSeInforma() {
        assertThat(reporter.report(NOW)).isEmpty();
        started(jdbcTemplate, "TARDIA", "sales", NOW.minusHours(1), NOW.plusSeconds(30));

        assertThat(reporter.report(NOW.plusMinutes(1))).extracting(IncompleteRequest::correlationId)
                .containsExactly("TARDIA");
    }

    @Test
    void siElCierreLlegaAntesDeSuperarElUmbralNoSeInforma(CapturedOutput output) {
        assertThat(reporter.report(NOW)).isEmpty();
        started(jdbcTemplate, "CERRADA", "identity", NOW.minusMinutes(4), NOW.minusMinutes(4));
        closed(jdbcTemplate, "CERRADA", "identity", NOW.minusMinutes(4), NOW.plusSeconds(30));

        assertThat(reporter.report(NOW.plusMinutes(2))).isEmpty();
        assertThat(output.getAll()).doesNotContain(DETAIL + "CERRADA,");
    }

    @Test
    void masAllaDelMaximoSeResumenSinDetalle(CapturedOutput output) {
        int total = IncompleteRequestReporter.MAX_DETAILED + 2;
        for (int i = 0; i < total; i++) {
            started(jdbcTemplate, "M-" + i, "identity", NOW.minusMinutes(10).plusSeconds(i), NOW.minusMinutes(10));
        }

        assertThat(reporter.report(NOW)).hasSize(total);
        assertThat(output.getAll()).contains("Auditoría: " + total + " solicitud(es) incompleta(s) nueva(s)")
                .contains("Auditoría: 2 solicitud(es) incompleta(s) más sin detalle");
        assertThat(occurrences(output.getAll(), DETAIL + "M-")).isEqualTo(IncompleteRequestReporter.MAX_DETAILED);
    }

    private static int occurrences(String text, String fragment) {
        return text.split(Pattern.quote(fragment), -1).length - 1;
    }
}
