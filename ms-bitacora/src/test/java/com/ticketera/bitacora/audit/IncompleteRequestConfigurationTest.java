package com.ticketera.bitacora.audit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Tarea 4.4: configuración del umbral y del intervalo. Un valor no positivo o ilegible impide iniciar. Se usa la
 * conversión de duraciones de Spring Boot ({@code 5m}, {@code 0s}), como en la aplicación.
 */
class IncompleteRequestConfigurationTest {

    private final ApplicationContextRunner finderRunner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withUserConfiguration(IncompleteRequestFinder.class);

    private final ApplicationContextRunner schedulingRunner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(IncompleteRequestReporter.class, () -> mock(IncompleteRequestReporter.class))
            .withUserConfiguration(IncompleteRequestScheduling.class);

    @Test
    void unUmbralPositivoSeCarga() {
        finderRunner.withPropertyValues("audit.incomplete.threshold=7m").run(context ->
                assertThat(context.getBean(IncompleteRequestFinder.class).threshold())
                        .isEqualTo(Duration.ofMinutes(7)));
    }

    @Test
    void unUmbralCeroONegativoImpideIniciar() {
        for (String value : new String[] {"0s", "-1m"}) {
            finderRunner.withPropertyValues("audit.incomplete.threshold=" + value).run(context -> {
                assertThat(context).as(value).hasFailed();
                assertThat(context.getStartupFailure()).rootCause()
                        .hasMessage("audit.incomplete.threshold debe ser una duración positiva.");
            });
        }
    }

    @Test
    void unUmbralIlegibleImpideIniciar() {
        finderRunner.withPropertyValues("audit.incomplete.threshold=cinco minutos")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void unIntervaloCeroONegativoImpideIniciar() {
        for (String value : new String[] {"0s", "-1s"}) {
            schedulingRunner.withPropertyValues("audit.incomplete.check-interval=" + value).run(context -> {
                assertThat(context).as(value).hasFailed();
                assertThat(context.getStartupFailure()).rootCause()
                        .hasMessage("audit.incomplete.check-interval debe ser una duración positiva.");
            });
        }
    }

    @Test
    void elAvisoPeriodicoSeDesactivaPorConfiguracion() {
        schedulingRunner.withPropertyValues("audit.incomplete.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(IncompleteRequestScheduling.class));
        schedulingRunner.run(context -> assertThat(context).hasSingleBean(IncompleteRequestScheduling.class));
    }
}
