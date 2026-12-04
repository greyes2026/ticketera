package com.ticketera.identidad.audit;

import com.rabbitmq.client.Channel;
import com.ticketera.identidad.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.ChannelProxy;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.connection.PublisherCallbackChannel;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.containers.RabbitMQContainer;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Comportamiento de spring-rabbit del que depende {@link AuditFallbackPublisher}, verificado con RabbitMQ real y la
 * configuración del servicio (confirmaciones correlacionadas, devoluciones y {@code mandatory}). Solo usa el
 * {@link RabbitTemplate} configurado; si una actualización de la librería cambia este comportamiento, estas pruebas
 * lo señalan antes que las de extremo a extremo.
 *
 * <ul>
 *   <li>Dentro del callback de {@link RabbitTemplate#invoke}, el canal ya está obtenido y abierto, y el envío usa ese
 *       mismo canal: el publicador comprueba ahí el plazo y el estado del canal justo antes de enviar.</li>
 *   <li>Sin ruta, el broker confirma con ack y devuelve el mensaje, que queda en
 *       {@link CorrelationData#getReturned()}: por eso un ack solo no cuenta como entrega.</li>
 *   <li>Al salir del callback el canal no se cierra: vuelve abierto a la caché y el siguiente {@code invoke} lo
 *       reutiliza.</li>
 *   <li>Salir del callback sin esperar la confirmación no impide el ack ni la entrega: el trabajador del publicador
 *       sale de {@code invoke} y el llamante espera el futuro de la confirmación.</li>
 * </ul>
 */
@DirtiesContext
class AuditInvokeConfirmValidationTest extends AbstractIntegrationTest {

    private static final String EXCHANGE = AuditTestTopology.EVENTS_EXCHANGE;
    private static final String ROUTING_KEY = AuditTestTopology.EVENTS_ROUTING_KEY;
    private static final String QUEUE = AuditTestTopology.EVENTS_QUEUE;
    private static final long CONFIRM_SECONDS = 10;

    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");

    static {
        RABBIT.start();
    }

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private RabbitAdmin rabbitAdmin;

    @BeforeEach
    void setUp() {
        rabbitAdmin.initialize();
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        rabbitAdmin.purgeQueue(QUEUE, false);
    }

    @AfterEach
    void tearDown() {
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
    }

    @Test
    void elCanalEstaObtenidoAntesDelCallbackYElEnvioLoUsa() throws Exception {
        String id = UUID.randomUUID().toString();
        CorrelationData correlation = new CorrelationData(id);
        AtomicReference<Channel> atEntry = new AtomicReference<>();
        AtomicReference<Channel> afterSend = new AtomicReference<>();
        AtomicLong seqBefore = new AtomicLong();
        AtomicLong seqAfter = new AtomicLong();
        AtomicReference<Boolean> openAtEntry = new AtomicReference<>();

        rabbitTemplate.invoke(operations -> {
            Channel channel = operations.execute(ch -> ch);
            atEntry.set(channel);
            openAtEntry.set(channel.isOpen());
            seqBefore.set(channel.getNextPublishSeqNo());
            operations.send(EXCHANGE, ROUTING_KEY, message(id), correlation);
            seqAfter.set(channel.getNextPublishSeqNo());
            afterSend.set(operations.execute(ch -> ch));
            return awaitConfirm(correlation);
        });

        assertThat(openAtEntry.get()).as("canal abierto al entrar al callback").isTrue();
        assertThat(afterSend.get()).as("el mismo canal antes y después del envío").isSameAs(atEntry.get());
        assertThat(seqAfter.get()).as("el envío usó ese canal").isEqualTo(seqBefore.get() + 1);
        assertThat(atEntry.get()).isInstanceOf(PublisherCallbackChannel.class);
    }

    @Test
    void sinRutaElMensajeVuelveYQuedaEnReturned() throws Exception {
        rabbitAdmin.removeBinding(AuditTestTopology.eventsBinding());
        String id = UUID.randomUUID().toString();
        CorrelationData correlation = new CorrelationData(id);

        CorrelationData.Confirm confirm = rabbitTemplate.invoke(operations -> {
            operations.send(EXCHANGE, ROUTING_KEY, message(id), correlation);
            return awaitConfirm(correlation);
        });

        assertThat(correlation.getReturned()).as("devuelto por falta de ruta").isNotNull();
        assertThat(correlation.getReturned().getReplyText()).isEqualTo("NO_ROUTE");
        assertThat(confirm.isAck()).as("el broker confirma el mensaje devuelto").isTrue();
        rabbitAdmin.declareBinding(AuditTestTopology.eventsBinding());
        assertThat(rabbitTemplate.receive(QUEUE, 500)).as("no llegó a la cola").isNull();
    }

    @Test
    void alSalirDelCallbackElCanalVuelveALaCacheAbiertoYSeReutiliza() throws Exception {
        String id = UUID.randomUUID().toString();
        CorrelationData correlation = new CorrelationData(id);
        AtomicReference<Channel> used = new AtomicReference<>();

        rabbitTemplate.invoke(operations -> {
            used.set(operations.execute(ch -> ch));
            operations.send(EXCHANGE, ROUTING_KEY, message(id), correlation);
            return awaitConfirm(correlation);
        });

        Channel channel = used.get();
        Channel target = ((ChannelProxy) channel).getTargetChannel();
        assertThat(channel.isOpen()).as("el canal no se cerró al salir").isTrue();
        assertThat(target).isNotNull();
        assertThat(target.isOpen()).isTrue();
        Channel next = rabbitTemplate.invoke(operations -> operations.execute(ch -> ch));
        assertThat(((ChannelProxy) next).getTargetChannel()).as("el siguiente invoke reutiliza el canal")
                .isSameAs(target);
    }

    @Test
    void salirDelCallbackSinEsperarNoImpideElAckNiLaEntrega() throws Exception {
        String id = UUID.randomUUID().toString();
        CorrelationData correlation = new CorrelationData(id);

        rabbitTemplate.invoke(operations -> {
            operations.send(EXCHANGE, ROUTING_KEY, message(id), correlation);
            return null;
        });

        CorrelationData.Confirm confirm = awaitConfirm(correlation);
        assertThat(confirm.isAck()).as("ack real, no un rechazo local por cierre del canal").isTrue();
        assertThat(confirm.getReason()).isNull();
        assertThat(correlation.getReturned()).isNull();
        Message received = rabbitTemplate.receive(QUEUE, 5_000);
        assertThat(received).as("el mensaje quedó en la cola").isNotNull();
        assertThat(new String(received.getBody(), StandardCharsets.UTF_8)).contains(id);
    }

    private static CorrelationData.Confirm awaitConfirm(CorrelationData correlation) {
        try {
            return correlation.getFuture().get(CONFIRM_SECONDS, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new IllegalStateException("sin confirmación", exception);
        }
    }

    private static Message message(String id) {
        return MessageBuilder.withBody(("{\"correlationId\":\"" + id + "\"}").getBytes(StandardCharsets.UTF_8))
                .setContentType("application/json")
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
    }
}
