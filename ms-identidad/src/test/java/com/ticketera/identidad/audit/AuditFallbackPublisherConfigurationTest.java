package com.ticketera.identidad.audit;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * B1, etapa 2b, paso 1: las tres propiedades del respaldo con plazo son opcionales y se configuran juntas o ninguna.
 * Sin ellas el respaldo con plazo queda deshabilitado; con valores fuera de rango o ilegibles el servicio no arranca.
 * Se usa la conversión de duraciones de Spring Boot, como en la aplicación.
 */
class AuditFallbackPublisherConfigurationTest {

    private static final String TIMEOUT = "audit.direct-publish.fallback-timeout=";
    private static final String CONCURRENT = "audit.direct-publish.fallback-max-concurrent=";
    private static final String PENDING = "audit.direct-publish.fallback-max-pending=";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(RabbitTemplate.class, () -> mock(RabbitTemplate.class))
            .withUserConfiguration(AuditFallbackPublisher.class);

    @Test
    void sinPropiedadesQuedaDeshabilitado() {
        runner.run(context -> assertThat(context.getBean(AuditFallbackPublisher.class).isEnabled()).isFalse());
    }

    @Test
    void conLasTresPropiedadesQuedaHabilitado() {
        runner.withPropertyValues(TIMEOUT + "2s", CONCURRENT + "2", PENDING + "4").run(context ->
                assertThat(context.getBean(AuditFallbackPublisher.class).isEnabled()).isTrue());
    }

    @Test
    void unaConfiguracionParcialImpideIniciar() {
        String[][] partial = {
                {TIMEOUT + "2s"}, {CONCURRENT + "2"}, {PENDING + "4"},
                {TIMEOUT + "2s", CONCURRENT + "2"}, {TIMEOUT + "2s", PENDING + "4"}, {CONCURRENT + "2", PENDING + "4"}};
        for (String[] values : partial) {
            runner.withPropertyValues(values).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).rootCause().hasMessage(AuditFallbackPublisher.ALL_OR_NONE);
            });
        }
    }

    @Test
    void losMinimosYMaximosSonValidos() {
        for (String[] values : new String[][] {
                {TIMEOUT + "1ms", CONCURRENT + "1", PENDING + "1"},
                {TIMEOUT + "2147483647ms", CONCURRENT + "2147483647", PENDING + "2147483647"}}) {
            runner.withPropertyValues(values).run(context ->
                    assertThat(context.getBean(AuditFallbackPublisher.class).isEnabled()).isTrue());
        }
    }

    @Test
    void unPlazoFueraDeRangoImpideIniciar() {
        for (String value : new String[] {"0s", "-1s", "500us", "2147483648ms", "106752d"}) {
            runner.withPropertyValues(TIMEOUT + value, CONCURRENT + "1", PENDING + "1").run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).rootCause()
                        .hasMessage(AuditFallbackPublisher.TIMEOUT_OUT_OF_RANGE);
            });
        }
    }

    @Test
    void cotasNoPositivasImpidenIniciar() {
        for (String value : new String[] {"0", "-1"}) {
            runner.withPropertyValues(TIMEOUT + "1s", CONCURRENT + value, PENDING + "1").run(context ->
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessage(AuditFallbackPublisher.MAX_CONCURRENT_OUT_OF_RANGE));
            runner.withPropertyValues(TIMEOUT + "1s", CONCURRENT + "1", PENDING + value).run(context ->
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessage(AuditFallbackPublisher.MAX_PENDING_OUT_OF_RANGE));
        }
    }

    @Test
    void valoresIlegiblesImpidenIniciar() {
        for (String[] values : new String[][] {
                {TIMEOUT + "pronto", CONCURRENT + "1", PENDING + "1"},
                {TIMEOUT + "1s", CONCURRENT + "muchos", PENDING + "1"},
                {TIMEOUT + "1s", CONCURRENT + "1", PENDING + "2147483648"}}) {
            runner.withPropertyValues(values).run(context -> assertThat(context).hasFailed());
        }
    }
}
