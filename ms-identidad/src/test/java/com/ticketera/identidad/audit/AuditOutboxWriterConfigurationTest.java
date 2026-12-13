package com.ticketera.identidad.audit;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * B1, etapa 1: {@code audit.outbox.statement-timeout} es opcional. Ausente, la inserción no ejecuta SQL adicional;
 * presente, se aplica con {@code SET LOCAL} antes del {@code INSERT}; un valor fuera de 1 ms a 2147483647 ms
 * (inclusive) o ilegible impide iniciar. Se usa la conversión de duraciones de Spring Boot, como en la aplicación.
 */
class AuditOutboxWriterConfigurationTest {

    private static final String INSERT =
            "INSERT INTO audit_outbox (correlation_id, event_type, event_payload) VALUES (?, ?, ?)";
    private static final String OUT_OF_RANGE =
            "audit.outbox.statement-timeout debe estar entre 1 ms y 2147483647 ms, inclusive.";

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(JdbcTemplate.class, () -> jdbcTemplate)
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
            .withUserConfiguration(AuditOutboxWriter.class);

    @Test
    void sinLaPropiedadNoSeEjecutaSqlAdicional() {
        runner.run(context -> {
            context.getBean(AuditOutboxWriter.class).insert("c-1", "INICIADA", "{}");
            verify(jdbcTemplate).update(INSERT, "c-1", "INICIADA", "{}");
            verify(jdbcTemplate, never()).execute(anyString());
        });
    }

    @Test
    void conLaPropiedadSeAplicaElLimiteAntesDelInsert() {
        runner.withPropertyValues("audit.outbox.statement-timeout=1500ms").run(context -> {
            context.getBean(AuditOutboxWriter.class).insert("c-1", "CIERRE", "{}");
            InOrder order = inOrder(jdbcTemplate);
            order.verify(jdbcTemplate).execute("SET LOCAL statement_timeout = 1500");
            order.verify(jdbcTemplate).update(INSERT, "c-1", "CIERRE", "{}");
        });
    }

    @Test
    void elMinimoYElMaximoSonValidos() {
        for (String value : new String[] {"1ms", "2147483647ms"}) {
            runner.withPropertyValues("audit.outbox.statement-timeout=" + value).run(context -> {
                assertThat(context).as(value).hasNotFailed();
                String millis = value.replace("ms", "");
                context.getBean(AuditOutboxWriter.class).insert("c-" + millis, "INICIADA", "{}");
                verify(jdbcTemplate).execute("SET LOCAL statement_timeout = " + millis);
            });
        }
    }

    @Test
    void unValorFueraDelRangoImpideIniciar() {
        for (String value : new String[] {"0s", "-1s", "500us", "2147483648ms", "106752d"}) {
            runner.withPropertyValues("audit.outbox.statement-timeout=" + value).run(context -> {
                assertThat(context).as(value).hasFailed();
                assertThat(context.getStartupFailure()).rootCause()
                        .hasMessage(OUT_OF_RANGE);
            });
        }
    }

    @Test
    void unValorIlegibleImpideIniciar() {
        runner.withPropertyValues("audit.outbox.statement-timeout=dos segundos")
                .run(context -> assertThat(context).hasFailed());
    }
}
