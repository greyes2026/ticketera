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

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.UUID;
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
    private static final String RESOLVED = "Auditoría: se registró el CIERRE de una solicitud informada como "
            + "incompleta (correlationId=";

    @Autowired
    private IncompleteRequestFinder finder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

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
                .contains("Auditoría: 1 solicitud(es) incompleta(s) sin informar: INICIADA sin CIERRE después de "
                        + "PT5M. No implica que la operación haya fallado.")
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
    void masAllaDelMaximoSeDifierenSinMarcarseComoInformadas(CapturedOutput output) {
        int total = IncompleteRequestReporter.MAX_DETAILED + 2;
        for (int i = 0; i < total; i++) {
            started(jdbcTemplate, "M-" + i, "identity", NOW.minusMinutes(10).plusSeconds(i), NOW.minusMinutes(10));
        }

        assertThat(reporter.report(NOW)).hasSize(IncompleteRequestReporter.MAX_DETAILED);
        assertThat(output.getAll()).contains("Auditoría: " + total + " solicitud(es) incompleta(s) sin informar")
                .contains("Auditoría: 2 solicitud(es) incompleta(s) más sin detalle; se detallarán en la próxima "
                        + "revisión.");
        assertThat(occurrences(output.getAll(), DETAIL + "M-")).isEqualTo(IncompleteRequestReporter.MAX_DETAILED);

        assertThat(reporter.report(NOW.plusMinutes(1))).as("las diferidas se detallan en la revisión siguiente")
                .extracting(IncompleteRequest::correlationId).containsExactly("M-50", "M-51");
        assertThat(output.getAll()).contains("Auditoría: 2 solicitud(es) incompleta(s) sin informar");
        assertThat(reporter.report(NOW.plusMinutes(2))).isEmpty();
        assertThat(occurrences(output.getAll(), DETAIL + "M-")).as("cada una una sola vez").isEqualTo(total);
    }

    /**
     * Regresión de la carrera del aviso: {@code created_at} toma la hora de inicio de la transacción que inserta, no
     * la de su confirmación. Una INICIADA antigua insertada en una transacción todavía abierta no es visible para la
     * revisión que corre en ese momento desde otra conexión; al confirmarse, la revisión siguiente debe informarla y
     * la posterior no debe repetirla. Usa la hora real de la base (como el aviso periódico), sin esperas.
     */
    @Test
    void unInicioAntiguoConfirmadoDespuesDeUnaRevisionSeInformaEnLaSiguienteYNoSeRepite(CapturedOutput output)
            throws Exception {
        assertThat(reporter.report()).as("revisión previa, sin incompletas").isEmpty();
        String correlationId = UUID.randomUUID().toString();

        try (Connection pending = dataSource.getConnection()) {
            pending.setAutoCommit(false);
            try (PreparedStatement insert = pending.prepareStatement("INSERT INTO audit_logs (correlation_id, "
                    + "event_type, service, occurred_at, method, path) VALUES (?, 'INICIADA', 'events', "
                    + "CURRENT_TIMESTAMP - INTERVAL '1 hour', 'GET', '/api/v1/events')")) {
                insert.setString(1, correlationId);
                insert.executeUpdate();
            }
            assertThat(ids(reporter.report())).as("sin confirmar, la revisión desde otra conexión no la ve")
                    .doesNotContain(correlationId);
            pending.commit();
        }

        assertThat(ids(reporter.report())).as("la revisión siguiente la informa").containsExactly(correlationId);
        assertThat(reporter.report()).as("la posterior no la repite").isEmpty();
        assertThat(occurrences(output.getAll(), DETAIL + correlationId + ",")).isEqualTo(1);
    }

    /** 2c.5, criterio 1: el CIERRE confirmado de una solicitud ya avisada se informa una vez, sin repetir el WARN. */
    @Test
    void elCierreDeUnaSolicitudYaInformadaSeInformaUnaSolaVezSinRepetirElAviso(CapturedOutput output) {
        started(jdbcTemplate, "TARDE", "identity", NOW.minusMinutes(10), NOW.minusMinutes(10));
        assertThat(ids(reporter.report(NOW))).containsExactly("TARDE");

        closed(jdbcTemplate, "TARDE", "identity", NOW.minusMinutes(10), NOW.plusSeconds(30));
        assertThat(reporter.report(NOW.plusMinutes(1))).as("sin nuevo aviso").isEmpty();
        assertThat(reporter.report(NOW.plusMinutes(2))).isEmpty();
        assertThat(reporter.report(NOW.plusMinutes(3))).isEmpty();

        assertThat(output.getAll()).contains(RESOLVED + "TARDE, service=identity, path=/api/v1/users).");
        assertThat(occurrences(output.getAll(), DETAIL + "TARDE,")).as("un solo WARN").isEqualTo(1);
        assertThat(occurrences(output.getAll(), RESOLVED + "TARDE,")).as("un solo INFO").isEqualTo(1);
    }

    /** 2c.5, criterio 1: un CIERRE anterior al aviso no genera INFO, se haya superado el umbral o no. */
    @Test
    void unCierreAnteriorAlAvisoNoGeneraInfo(CapturedOutput output) {
        assertThat(reporter.report(NOW)).isEmpty();
        started(jdbcTemplate, "ANTES-DEL-UMBRAL", "identity", NOW.minusMinutes(4), NOW.minusMinutes(4));
        closed(jdbcTemplate, "ANTES-DEL-UMBRAL", "identity", NOW.minusMinutes(4), NOW.plusSeconds(10));
        started(jdbcTemplate, "ANTES-DE-REVISAR", "events", NOW.minusMinutes(9), NOW.minusMinutes(9));
        closed(jdbcTemplate, "ANTES-DE-REVISAR", "events", NOW.minusMinutes(9), NOW.plusSeconds(20));

        assertThat(reporter.report(NOW.plusMinutes(2))).isEmpty();
        assertThat(reporter.report(NOW.plusMinutes(3))).isEmpty();
        assertThat(output.getAll()).doesNotContain(DETAIL + "ANTES-", RESOLVED);
    }

    /**
     * 2c.5, criterio 1: que una solicitud avisada deje de figurar entre las incompletas no basta; sin CIERRE
     * registrado no se informa su resolución ni se repite el aviso. Cuando el CIERRE se registra, se informa una vez.
     */
    @Test
    void sinCierreRegistradoNoSeDeduceLaResolucion(CapturedOutput output) {
        started(jdbcTemplate, "SIN-CIERRE", "sales", NOW.minusMinutes(10), NOW.minusMinutes(10));
        assertThat(ids(reporter.report(NOW))).containsExactly("SIN-CIERRE");

        jdbcTemplate.update("DELETE FROM audit_logs WHERE correlation_id = 'SIN-CIERRE'");
        assertThat(reporter.report(NOW.plusMinutes(1))).isEmpty();
        assertThat(output.getAll()).as("desapareció del lote, pero no hay CIERRE").doesNotContain(RESOLVED);

        closed(jdbcTemplate, "SIN-CIERRE", "sales", NOW.minusMinutes(10), NOW.plusMinutes(1));
        assertThat(reporter.report(NOW.plusMinutes(2))).isEmpty();
        assertThat(reporter.report(NOW.plusMinutes(3))).isEmpty();
        assertThat(occurrences(output.getAll(), RESOLVED + "SIN-CIERRE,")).isEqualTo(1);
        assertThat(occurrences(output.getAll(), DETAIL + "SIN-CIERRE,")).isEqualTo(1);
    }

    /**
     * 2c.5, criterio 2: se conserva el diferimiento por encima de {@link IncompleteRequestReporter#MAX_DETAILED}.
     * Una diferida que se cierra antes de detallarse no genera INFO; una detallada que se cierra, sí, una vez.
     */
    @Test
    void conDiferimientoSoloLasYaInformadasGeneranInfoAlCerrarse(CapturedOutput output) {
        int total = IncompleteRequestReporter.MAX_DETAILED + 2;
        for (int i = 0; i < total; i++) {
            started(jdbcTemplate, "D-" + i, "identity", NOW.minusMinutes(10).plusSeconds(i), NOW.minusMinutes(10));
        }
        assertThat(reporter.report(NOW)).hasSize(IncompleteRequestReporter.MAX_DETAILED);
        assertThat(output.getAll()).contains("Auditoría: 2 solicitud(es) incompleta(s) más sin detalle; se "
                + "detallarán en la próxima revisión.");

        closed(jdbcTemplate, "D-0", "identity", NOW.minusMinutes(10), NOW.plusSeconds(30));
        closed(jdbcTemplate, "D-50", "identity", NOW.minusMinutes(10), NOW.plusSeconds(30));
        assertThat(ids(reporter.report(NOW.plusMinutes(1)))).as("solo la diferida que sigue incompleta")
                .containsExactly("D-51");
        assertThat(reporter.report(NOW.plusMinutes(2))).isEmpty();

        assertThat(occurrences(output.getAll(), RESOLVED + "D-0,")).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(RESOLVED + "D-50,", DETAIL + "D-50,");
        assertThat(occurrences(output.getAll(), RESOLVED)).as("ningún otro INFO").isEqualTo(1);
        assertThat(occurrences(output.getAll(), DETAIL + "D-")).as("cada aviso una sola vez").isEqualTo(total - 1);
    }

    private static List<String> ids(List<IncompleteRequest> requests) {
        return requests.stream().map(IncompleteRequest::correlationId).toList();
    }

    private static int occurrences(String text, String fragment) {
        return text.split(Pattern.quote(fragment), -1).length - 1;
    }
}
