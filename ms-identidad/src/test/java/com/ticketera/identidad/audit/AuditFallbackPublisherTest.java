package com.ticketera.identidad.audit;

import com.rabbitmq.client.Channel;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Outcome;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Reason;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.ChannelCallback;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * B1, etapa 2b, paso 1: respaldo con plazo, sin broker. {@link RabbitTemplate#invoke} y {@link RabbitOperations} son
 * dobles; el orden lo fijan latches y la prueba decide cuándo (y si) se completa cada confirmación. Las cotas de
 * tiempo son solo superiores y con margen amplio, salvo donde se verifica que el plazo no se reinicia.
 */
@ExtendWith(OutputCaptureExtension.class)
class AuditFallbackPublisherTest {

    private static final Duration LONG = Duration.ofSeconds(10);
    private static final Duration SHORT = Duration.ofMillis(250);
    private static final long PROMPTLY_MILLIS = 2_000;

    private final RabbitTemplate template = mock(RabbitTemplate.class);
    private final RabbitOperations operations = mock(RabbitOperations.class);
    private final Channel channel = mock(Channel.class);
    private final AtomicBoolean channelOpen = new AtomicBoolean(true);
    private final List<CorrelationData> sent = new CopyOnWriteArrayList<>();
    private volatile Consumer<CorrelationData> onSend = correlation -> { };
    private final AtomicInteger calls = new AtomicInteger();
    private AuditFallbackPublisher publisher;

    @BeforeEach
    void setUp() throws Exception {
        doAnswer(invocation -> channelOpen.get()).when(channel).isOpen();
        doAnswer(invocation -> ((ChannelCallback<?>) invocation.getArgument(0)).doInRabbit(channel))
                .when(operations).execute(any());
        doAnswer(invocation -> ((RabbitTemplate.OperationsCallback<?>) invocation.getArgument(0))
                .doInRabbit(operations)).when(template).invoke(any());
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            sent.add(correlation);
            onSend.accept(correlation);
            return null;
        }).when(operations).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
    }

    @AfterEach
    void tearDown() {
        if (publisher != null) {
            publisher.destroy();
        }
    }

    @Test
    void unaConfirmacionATiempoEsConfirmadaYLiberaElCupo() {
        publisher = publisher(LONG, 2, 2);
        onSend = correlation -> ack(correlation);

        assertThat(call()).isEqualTo(new Result(Outcome.CONFIRMADA, Reason.ACK));
        assertThat(publisher.releases()).isEqualTo(1);
        assertThat(publisher.availablePermits()).isEqualTo(2);
    }

    @Test
    void losMotivosSinRutaNackYVencimientoTienenLogsDistintos(CapturedOutput output) {
        publisher = publisher(SHORT, 3, 3);

        onSend = correlation -> {
            correlation.setReturned(new ReturnedMessage(AuditDirectPublisher.message("{}"), 312, "NO_ROUTE",
                    AuditDirectPublisher.EXCHANGE, AuditDirectPublisher.ROUTING_KEY));
            ack(correlation);
        };
        assertThat(call()).isEqualTo(new Result(Outcome.NO_CONFIRMADA, Reason.SIN_RUTA));
        onSend = correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(false, null));
        assertThat(call()).isEqualTo(new Result(Outcome.NO_CONFIRMADA, Reason.NACK_DEL_BROKER));
        onSend = correlation -> { };
        assertThat(call()).isEqualTo(new Result(Outcome.NO_CONFIRMADA, Reason.VENCIDA_SIN_CONFIRMACION));

        assertThat(output.getAll())
                .contains("el broker devolvió la publicación de INICIADA sin ruta (correlationId=c-1, "
                        + "motivo=SIN_RUTA, respuesta=NO_ROUTE); no se enrutó a ninguna cola.")
                .contains("el broker no confirmó la publicación de INICIADA (correlationId=c-2, "
                        + "motivo=NACK_DEL_BROKER); no se sabe si llegó a alguna cola.")
                .contains("sin confirmación de INICIADA dentro del plazo (correlationId=c-3, "
                        + "motivo=VENCIDA_SIN_CONFIRMACION); resultado incierto, el evento pudo haberse publicado.")
                .doesNotContain("no se entregó");
    }

    @Test
    void unRechazoLocalPorCierreDelCanalEsIncierto(CapturedOutput output) {
        publisher = publisher(LONG, 1, 1);
        onSend = correlation -> correlation.getFuture()
                .complete(new CorrelationData.Confirm(false, "Channel closed by application"));

        assertThat(call()).isEqualTo(new Result(Outcome.NO_CONFIRMADA, Reason.CANAL_CERRADO));
        assertThat(output.getAll()).contains("se cerró el canal antes de confirmar INICIADA (correlationId=c-1, "
                + "motivo=CANAL_CERRADO, causa=Channel closed by application); resultado incierto.");
        assertThat(publisher.releases()).isEqualTo(1);
    }

    @Test
    void unSendQueFallaConPendienteRetieneElCupoHastaQueSeResuelve() {
        publisher = publisher(LONG, 1, 1);
        onSend = correlation -> {
            throw new AmqpException("fallo de escritura");
        };

        long start = System.nanoTime();
        assertThat(call()).as("no espera ningún ack").isEqualTo(new Result(Outcome.NO_CONFIRMADA,
                Reason.ERROR_DE_ENVIO));
        assertThat(elapsedMillis(start)).isLessThan(PROMPTLY_MILLIS);
        assertThat(channel.isOpen()).isTrue();
        assertThat(call()).isEqualTo(new Result(Outcome.OMITIDA, Reason.SIN_CUPO));
        verify(template, times(1)).invoke(any());
        assertThat(publisher.releases()).isZero();

        sent.get(0).getFuture().complete(new CorrelationData.Confirm(false, "Channel closed by application"));
        assertThat(publisher.releases()).isEqualTo(1);
        assertThat(publisher.availablePermits()).isEqualTo(1);
        sent.get(0).getFuture().complete(new CorrelationData.Confirm(true, null));
        assertThat(publisher.releases()).as("una sola liberación").isEqualTo(1);

        onSend = correlation -> ack(correlation);
        assertThat(call()).isEqualTo(new Result(Outcome.CONFIRMADA, Reason.ACK));
        verify(template, times(2)).invoke(any());
    }

    @Test
    void unSendQueFallaConElCanalCerradoRetieneElCupoHastaElRechazoLocal() {
        publisher = publisher(LONG, 1, 1);
        onSend = correlation -> {
            channelOpen.set(false);
            throw new AmqpException("canal cerrado durante el envío");
        };

        assertThat(call()).isEqualTo(new Result(Outcome.NO_CONFIRMADA, Reason.ERROR_DE_ENVIO));
        assertThat(channel.isOpen()).isFalse();
        assertThat(sent.get(0).getFuture()).isNotDone();
        assertThat(call()).as("el canal cerrado no libera el cupo").isEqualTo(new Result(Outcome.OMITIDA,
                Reason.SIN_CUPO));
        verify(template, times(1)).invoke(any());
        assertThat(publisher.releases()).isZero();

        sent.get(0).getFuture().complete(new CorrelationData.Confirm(false, "Channel closed by application"));
        assertThat(publisher.releases()).isEqualTo(1);
        assertThat(publisher.availablePermits()).isEqualTo(1);
        sent.get(0).getFuture().complete(new CorrelationData.Confirm(false, "otra vez"));
        assertThat(publisher.releases()).as("una sola liberación").isEqualTo(1);

        channelOpen.set(true);
        onSend = correlation -> ack(correlation);
        assertThat(call()).isEqualTo(new Result(Outcome.CONFIRMADA, Reason.ACK));
        verify(template, times(2)).invoke(any());
    }

    @Test
    void elCupoNoSeLiberaSinCompletarseElFuturo() {
        publisher = publisher(SHORT, 1, 1);
        onSend = correlation -> {
            channelOpen.set(false);
            throw new AmqpException("fallo de escritura");
        };

        assertThat(call().reason()).isEqualTo(Reason.ERROR_DE_ENVIO);
        await().during(Duration.ofMillis(600)).atMost(Duration.ofSeconds(2))
                .until(() -> publisher.releases() == 0 && publisher.availablePermits() == 0);

        sent.get(0).getFuture().complete(new CorrelationData.Confirm(false, "Channel closed by application"));
        assertThat(publisher.releases()).isEqualTo(1);
    }

    @Test
    void losPendientesNoCrecenAunqueVenzanVariosPlazosSeguidos() {
        publisher = publisher(SHORT, 4, 2);

        assertThat(call().reason()).isEqualTo(Reason.VENCIDA_SIN_CONFIRMACION);
        assertThat(call().reason()).isEqualTo(Reason.VENCIDA_SIN_CONFIRMACION);
        long start = System.nanoTime();
        for (int i = 0; i < 8; i++) {
            assertThat(call()).isEqualTo(new Result(Outcome.OMITIDA, Reason.SIN_CUPO));
        }
        assertThat(elapsedMillis(start)).as("sin cupo, enseguida").isLessThan(PROMPTLY_MILLIS);
        verify(operations, times(2)).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        verify(template, times(2)).invoke(any());
        assertThat(publisher.availablePermits()).isZero();

        ack(sent.get(0));
        assertThat(publisher.availablePermits()).isEqualTo(1);
        onSend = correlation -> ack(correlation);
        assertThat(call()).isEqualTo(new Result(Outcome.CONFIRMADA, Reason.ACK));
        assertThat(publisher.availablePermits()).isEqualTo(1);
    }

    @Test
    void sinEnvioNoSeEsperaNingunAck() {
        publisher = publisher(LONG, 1, 1);
        channelOpen.set(false);

        long start = System.nanoTime();
        assertThat(call()).isEqualTo(new Result(Outcome.OMITIDA, Reason.CANAL_CERRADO_ANTES_DEL_ENVIO));
        assertThat(elapsedMillis(start)).isLessThan(PROMPTLY_MILLIS);
        verify(operations, never()).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        assertThat(publisher.releases()).isEqualTo(1);
        assertThat(publisher.availablePermits()).isEqualTo(1);
    }

    @Test
    void unErrorAlObtenerLaConexionOElCanalSeOmiteSinEnviar() {
        publisher = publisher(LONG, 1, 1);
        doAnswer(invocation -> {
            throw new AmqpConnectException(new IOException("sin conexión"));
        }).when(template).invoke(any());
        assertThat(call()).isEqualTo(new Result(Outcome.OMITIDA, Reason.ERROR_DE_CONEXION_O_CANAL));

        doAnswer(invocation -> ((RabbitTemplate.OperationsCallback<?>) invocation.getArgument(0))
                .doInRabbit(operations)).when(template).invoke(any());
        doAnswer(invocation -> {
            throw new AmqpException("sin canal");
        }).when(operations).execute(any());
        assertThat(call()).isEqualTo(new Result(Outcome.OMITIDA, Reason.ERROR_DE_CONEXION_O_CANAL));

        verify(operations, never()).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        assertThat(publisher.releases()).isEqualTo(2);
        assertThat(publisher.availablePermits()).isEqualTo(1);
    }

    @Test
    void elVencimientoNoSeReiniciaEntreLasDosEsperas() {
        publisher = publisher(Duration.ofMillis(1_500), 1, 1);
        doAnswer(invocation -> {
            Thread.sleep(1_000);
            return ((RabbitTemplate.OperationsCallback<?>) invocation.getArgument(0)).doInRabbit(operations);
        }).when(template).invoke(any());

        long start = System.nanoTime();
        assertThat(call()).isEqualTo(new Result(Outcome.NO_CONFIRMADA, Reason.VENCIDA_SIN_CONFIRMACION));
        // Con el plazo reiniciado tras el envío, la espera total sería de unos 2500 ms.
        assertThat(elapsedMillis(start)).isGreaterThanOrEqualTo(1_400).isLessThan(2_200);
    }

    @Test
    void conLosTrabajadoresOcupadosSeOmiteEnseguida() throws Exception {
        publisher = publisher(SHORT, 1, 3);
        CountDownLatch release = new CountDownLatch(1);
        onSend = correlation -> awaitUninterruptibly(release);

        assertThat(call().reason()).isEqualTo(Reason.VENCIDA_SIN_CONFIRMACION);
        long start = System.nanoTime();
        assertThat(call()).isEqualTo(new Result(Outcome.OMITIDA, Reason.SIN_TRABAJADOR));
        assertThat(elapsedMillis(start)).isLessThan(PROMPTLY_MILLIS);
        assertThat(publisher.releases()).as("el omitido libera su cupo").isEqualTo(1);

        onSend = correlation -> ack(correlation);
        release.countDown();
        ack(sent.get(0));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(call().reason()).isEqualTo(Reason.ACK));
    }

    @Test
    void siElCanalSeObtieneDespuesDelVencimientoNoSeEnvia() throws Exception {
        publisher = publisher(SHORT, 1, 1);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        doAnswer(invocation -> {
            try {
                go.await();
                return ((RabbitTemplate.OperationsCallback<?>) invocation.getArgument(0)).doInRabbit(operations);
            } finally {
                done.countDown();
            }
        }).when(template).invoke(any());

        assertThat(call()).isEqualTo(new Result(Outcome.OMITIDA, Reason.PLAZO_VENCIDO_ANTES_DEL_ENVIO));
        assertThat(publisher.releases()).isEqualTo(1);
        assertThat(publisher.availablePermits()).isEqualTo(1);

        go.countDown();
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        verify(operations, never()).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        assertThat(publisher.releases()).as("una sola liberación").isEqualTo(1);
    }

    @Test
    void unEnvioTrabadoSigueDespuesDelVencimientoSinInterrumpirse() throws Exception {
        publisher = publisher(SHORT, 1, 1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch returned = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        onSend = correlation -> {
            awaitUninterruptibly(release);
            interrupted.set(Thread.currentThread().isInterrupted());
            returned.countDown();
        };

        assertThat(call()).isEqualTo(new Result(Outcome.NO_CONFIRMADA, Reason.VENCIDA_SIN_CONFIRMACION));
        assertThat(returned.getCount()).as("el trabajador sigue dentro de send").isEqualTo(1);
        assertThat(publisher.availablePermits()).isZero();

        release.countDown();
        assertThat(returned.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(interrupted).as("no se interrumpió al trabajador").isFalse();
        assertThat(publisher.availablePermits()).as("el cupo sigue tomado sin confirmación").isZero();
        ack(sent.get(0));
        assertThat(publisher.releases()).isEqualTo(1);
        assertThat(publisher.availablePermits()).isEqualTo(1);
    }

    @Test
    void unaConfirmacionTardiaNoCambiaElResultadoYLiberaElCupo(CapturedOutput output) {
        publisher = publisher(SHORT, 1, 1);

        Result result = call();
        assertThat(result).isEqualTo(new Result(Outcome.NO_CONFIRMADA, Reason.VENCIDA_SIN_CONFIRMACION));
        assertThat(publisher.availablePermits()).isZero();
        assertThat(output.getAll()).doesNotContain("confirmación tardía");

        ack(sent.get(0));
        assertThat(output.getAll())
                .contains("confirmación tardía de INICIADA (correlationId=c-1, ack=true, devuelto=false).");
        assertThat(result.reason()).isEqualTo(Reason.VENCIDA_SIN_CONFIRMACION);
        assertThat(publisher.releases()).isEqualTo(1);
        assertThat(publisher.availablePermits()).isEqualTo(1);
    }

    @Test
    void sinConfiguracionNoEstaHabilitadoYNoPublica() {
        publisher = new AuditFallbackPublisher(template, null, null, null);

        assertThat(publisher.isEnabled()).isFalse();
        assertThatThrownBy(this::call).isInstanceOf(IllegalStateException.class);
        verify(template, never()).invoke(any());
    }

    private AuditFallbackPublisher publisher(Duration timeout, int maxConcurrent, int maxPending) {
        return new AuditFallbackPublisher(template, timeout, maxConcurrent, maxPending);
    }

    private Result call() {
        return publisher.publish("c-" + calls.incrementAndGet(), "INICIADA", "{}");
    }

    private static void ack(CorrelationData correlation) {
        correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
    }

    private static long elapsedMillis(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    /** Espera ignorando interrupciones, como una escritura bloqueada que no responde a la cancelación. */
    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException exception) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
