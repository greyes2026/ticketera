package com.ticketera.identidad.audit;

import com.ticketera.identidad.audit.AuditFallbackPublisher.Outcome;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Reason;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.QueryTimeoutException;

import java.time.Duration;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * B1, etapa 2b, paso 2: selección del respaldo en {@link AuditRecorder}. Primero la outbox; si falla y el bloqueo
 * ya se conoce, no se usa ningún publicador; si no, se usa uno solo: el respaldo con plazo si está habilitado y, si
 * no, la publicación directa. Un resultado distinto de {@code CONFIRMADA} no se reintenta por el otro camino.
 */
@ExtendWith(OutputCaptureExtension.class)
class AuditRecorderFallbackSelectionTest {

    private static final String RETRY_LOG = "falló también la publicación directa";

    private final AuditOutboxWriter outboxWriter = mock(AuditOutboxWriter.class);
    private final AuditDirectPublisher directPublisher = mock(AuditDirectPublisher.class);
    private final AuditPublishConnectionState connectionState = mock(AuditPublishConnectionState.class);
    private final AuditFallbackPublisher fallbackPublisher = mock(AuditFallbackPublisher.class);
    private AuditFallbackPublisher realFallbackPublisher;

    @AfterEach
    void tearDown() {
        if (realFallbackPublisher != null) {
            realFallbackPublisher.destroy();
        }
    }

    @Test
    void conLaOutboxDisponibleNoSeUsaNingunPublicador() {
        when(fallbackPublisher.isEnabled()).thenReturn(true);

        assertThat(recorder(fallbackPublisher).record("c-1", "INICIADA", "{}")).isTrue();
        verify(outboxWriter).insert("c-1", "INICIADA", "{}");
        verifyNoInteractions(directPublisher, fallbackPublisher, connectionState);
    }

    @Test
    void conBloqueoConocidoSeOmitenAmbosPublicadores(CapturedOutput output) {
        failOutbox();
        when(connectionState.isCurrentConnectionBlocked()).thenReturn(true);
        when(fallbackPublisher.isEnabled()).thenReturn(true);

        assertThat(recorder(fallbackPublisher).record("c-1", "INICIADA", "{}")).isFalse();
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());
        verify(fallbackPublisher, never()).publish(anyString(), anyString(), anyString());
        assertThat(output.getAll()).contains("está bloqueada por el broker; se omite la publicación directa.");
    }

    @Test
    void conElRespaldoConPlazoDeshabilitadoSeUsaSoloLaPublicacionDirecta() {
        failOutbox();
        when(fallbackPublisher.isEnabled()).thenReturn(false);
        when(directPublisher.publish("c-1", "INICIADA", "{}")).thenReturn(true);
        when(directPublisher.publish("c-2", "CIERRE", "{}")).thenReturn(false);

        AuditRecorder recorder = recorder(fallbackPublisher);
        assertThat(recorder.record("c-1", "INICIADA", "{}")).isTrue();
        assertThat(recorder.record("c-2", "CIERRE", "{}")).isFalse();
        verify(fallbackPublisher, never()).publish(anyString(), anyString(), anyString());
    }

    @ParameterizedTest
    @EnumSource(Reason.class)
    void conElRespaldoConPlazoHabilitadoSeUsaSoloEseYSoloConfirmadaCuentaComoRegistrado(Reason reason,
                                                                                       CapturedOutput output) {
        failOutbox();
        when(fallbackPublisher.isEnabled()).thenReturn(true);
        when(fallbackPublisher.publish("c-1", "INICIADA", "{}")).thenReturn(new Result(reason.outcome(), reason));

        assertThat(recorder(fallbackPublisher).record("c-1", "INICIADA", "{}"))
                .isEqualTo(reason.outcome() == Outcome.CONFIRMADA);
        verify(fallbackPublisher).publish("c-1", "INICIADA", "{}");
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());
        assertThat(output.getAll()).contains("se intenta la publicación directa con plazo.")
                .as("el motivo lo registra el publicador, no se repite").doesNotContain(RETRY_LOG, reason.name());
    }

    /**
     * Con el publicador real y un envío que nunca se confirma: el resultado es incierto, el evento no cuenta como
     * registrado y no hay un segundo envío, ni por la publicación directa ni por el respaldo con plazo.
     */
    @Test
    void unVencimientoInciertoNoProvocaUnSegundoEnvio(CapturedOutput output) throws Exception {
        failOutbox();
        RabbitTemplate template = mock(RabbitTemplate.class);
        RabbitOperations operations = mock(RabbitOperations.class);
        com.rabbitmq.client.Channel channel = mock(com.rabbitmq.client.Channel.class);
        when(channel.isOpen()).thenReturn(true);
        doAnswer(invocation -> channel).when(operations).execute(any());
        doAnswer(invocation -> ((RabbitTemplate.OperationsCallback<?>) invocation.getArgument(0))
                .doInRabbit(operations)).when(template).invoke(any());
        realFallbackPublisher = new AuditFallbackPublisher(template, Duration.ofMillis(250), 2, 2);

        assertThat(recorder(realFallbackPublisher).record("c-1", "INICIADA", "{}")).isFalse();
        await().during(Duration.ofMillis(600)).atMost(Duration.ofSeconds(2)).until(() ->
                mockingDetails(operations).getInvocations().stream()
                        .filter(invocation -> invocation.getMethod().getName().equals("send")).count() == 1);
        verify(operations).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());
        verify(template, never()).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        assertThat(occurrences(output.getAll(), "motivo=VENCIDA_SIN_CONFIRMACION")).as("un solo log del motivo")
                .isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(RETRY_LOG);
    }

    private AuditRecorder recorder(AuditFallbackPublisher publisher) {
        return new AuditRecorder(outboxWriter, directPublisher, connectionState, publisher);
    }

    private void failOutbox() {
        doThrow(new QueryTimeoutException("límite de la sentencia")).when(outboxWriter)
                .insert(anyString(), anyString(), anyString());
    }

    private static int occurrences(String text, String fragment) {
        return text.split(Pattern.quote(fragment), -1).length - 1;
    }
}
