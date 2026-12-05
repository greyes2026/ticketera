package com.ticketera.bitacora.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.ticketera.bitacora.audit.AuditLogRepository.AuditLogEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Consumidor central de {@code audit.events} (tarea 4.3, contratos-v2.md, sección 3):
 * <ol>
 *   <li>persiste el evento en {@code audit_logs}; si ya existía ({@code correlationId} y {@code eventType}), no
 *       crea otra fila. Un {@code CIERRE} se acepta aunque su {@code INICIADA} todavía no haya llegado: ambos se
 *       asocian por {@code correlationId};</li>
 *   <li>con la persistencia confirmada, confirma el consumo a RabbitMQ;</li>
 *   <li>publica el ACK de aplicación al servicio emisor, también para un duplicado. Si el ACK no se puede
 *       publicar, registra un aviso: el emisor conserva el evento pendiente y lo reenvía.</li>
 * </ol>
 * Si falla la persistencia, no confirma ni publica el ACK: espera (con espera creciente mientras las fallas
 * continúen) y devuelve el mensaje a la cola, para no perderlo ni reintentar en un bucle inmediato. Un mensaje
 * mal formado se rechaza sin reencolar (no hay DLQ). Los logs no incluyen el cuerpo del mensaje.
 */
@Component
public class AuditEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(AuditEventConsumer.class);

    /** Servicios emisores con cola de ACK (contratos-v2.md, sección 3). */
    static final Set<String> SERVICES = Set.of("identity", "audit", "events", "sales");
    private static final Set<String> AUTHENTICATION_RESULTS = Set.of("AUTHENTICATED", "UNAUTHENTICATED",
            "NOT_REQUIRED");
    /** Longitudes de las columnas de {@code audit_logs}. */
    private static final int MAX_ID_LENGTH = 255;
    private static final int MAX_METHOD_LENGTH = 10;
    private static final int MAX_PATH_LENGTH = 255;

    private final AuditLogRepository repository;
    private final AuditAckPublisher ackPublisher;
    private final ObjectMapper objectMapper;
    private final Duration initialRetryInterval;
    private final Duration maxRetryInterval;
    private final AtomicInteger consecutiveFailures = new AtomicInteger();

    public AuditEventConsumer(AuditLogRepository repository, AuditAckPublisher ackPublisher,
                              ObjectMapper objectMapper,
                              @Value("${audit.consumer.retry.initial-interval:1s}") Duration initialRetryInterval,
                              @Value("${audit.consumer.retry.max-interval:30s}") Duration maxRetryInterval) {
        this.repository = repository;
        this.ackPublisher = ackPublisher;
        this.objectMapper = objectMapper;
        this.initialRetryInterval = initialRetryInterval;
        this.maxRetryInterval = maxRetryInterval;
    }

    @RabbitListener(queues = AuditTopologyConfig.EVENTS_QUEUE,
            containerFactory = AuditEventConsumerConfig.CONTAINER_FACTORY,
            autoStartup = "${audit.consumer.enabled:true}")
    public void onEvent(Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        AuditLogEntry entry = parse(message);
        if (entry == null) {
            channel.basicReject(deliveryTag, false);
            return;
        }

        boolean inserted;
        try {
            inserted = repository.insertIfAbsent(entry);
        } catch (RuntimeException exception) {
            Duration delay = nextDelay();
            log.warn("Auditoría central: no se pudo persistir {} (correlationId={}, service={}, causa={}); se "
                            + "devuelve a la cola en {} ms.", entry.eventType(), entry.correlationId(), entry.service(),
                    exception.getClass().getSimpleName(), delay.toMillis());
            pause(delay);
            channel.basicNack(deliveryTag, false, true);
            return;
        }
        consecutiveFailures.set(0);
        channel.basicAck(deliveryTag, false);
        if (!inserted) {
            log.debug("Auditoría central: {} duplicado (correlationId={}, service={}); se reenvía el ACK.",
                    entry.eventType(), entry.correlationId(), entry.service());
        }

        if (!ackPublisher.publish(entry.service(), entry.correlationId(), entry.eventType())) {
            log.warn("Auditoría central: no se pudo publicar el ACK de {} (correlationId={}, service={}); el "
                            + "emisor conserva el evento pendiente y lo reenviará.", entry.eventType(),
                    entry.correlationId(), entry.service());
        }
    }

    /** Espera antes de reencolar: el intervalo inicial, duplicado en cada falla consecutiva, hasta el máximo. */
    private Duration nextDelay() {
        int failures = consecutiveFailures.incrementAndGet();
        long millis = initialRetryInterval.toMillis();
        for (int i = 1; i < failures && millis < maxRetryInterval.toMillis(); i++) {
            millis *= 2;
        }
        return Duration.ofMillis(Math.min(millis, maxRetryInterval.toMillis()));
    }

    private static void pause(Duration delay) {
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    /** @return el evento si cumple el contrato; si no, {@code null} después de registrar el motivo. */
    private AuditLogEntry parse(Message message) {
        JsonNode node;
        try {
            node = objectMapper.readTree(message.getBody());
        } catch (IOException | RuntimeException exception) {
            return reject("no es JSON válido");
        }
        if (node == null || !node.isObject()) {
            return reject("no es un objeto JSON");
        }
        String correlationId = text(node, "correlationId");
        if (!present(correlationId, MAX_ID_LENGTH)) {
            return reject("correlationId ausente o inválido");
        }
        String eventType = text(node, "eventType");
        if (!AuditEvents.STARTED.equals(eventType) && !AuditEvents.CLOSED.equals(eventType)) {
            return reject("eventType desconocido");
        }
        // Set.of(...).contains(null) lanza NullPointerException: un campo ausente, nulo o de otro tipo se rechaza
        // antes de consultar el conjunto.
        String service = text(node, "service");
        if (service == null || !SERVICES.contains(service)) {
            return reject("service desconocido");
        }
        OffsetDateTime occurredAt;
        try {
            String value = text(node, "occurredAt");
            if (value == null) {
                return reject("occurredAt ausente");
            }
            occurredAt = OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        } catch (DateTimeParseException exception) {
            return reject("occurredAt sin formato ISO 8601 con desplazamiento");
        }

        if (AuditEvents.STARTED.equals(eventType)) {
            String method = text(node, "method");
            String path = text(node, "path");
            if (!present(method, MAX_METHOD_LENGTH) || !present(path, MAX_PATH_LENGTH)) {
                return reject("INICIADA sin method o path válidos");
            }
            return new AuditLogEntry(correlationId, eventType, service, occurredAt, method, path,
                    null, null, null, null, null, null);
        }

        String authenticationResult = text(node, "authenticationResult");
        if (authenticationResult == null || !AUTHENTICATION_RESULTS.contains(authenticationResult)) {
            return reject("CIERRE sin authenticationResult válido");
        }
        JsonNode httpStatus = node.get("httpStatus");
        // canConvertToInt() antes de asInt(): un entero fuera de int se truncaría (4294967496 daría 200).
        if (httpStatus == null || !httpStatus.isIntegralNumber() || !httpStatus.canConvertToInt()
                || httpStatus.asInt() < 100 || httpStatus.asInt() > 599) {
            return reject("CIERRE sin httpStatus válido");
        }
        JsonNode durationMs = node.get("durationMs");
        if (durationMs == null || !durationMs.isIntegralNumber() || !durationMs.canConvertToLong()
                || durationMs.asLong() < 0) {
            return reject("CIERRE sin durationMs válido");
        }
        String parentCorrelationId;
        String userId;
        String roles;
        try {
            parentCorrelationId = optionalText(node, "parentCorrelationId");
            userId = optionalText(node, "userId");
            roles = optionalRoles(node);
        } catch (IllegalArgumentException exception) {
            return reject("CIERRE con " + exception.getMessage() + " inválido");
        }
        return new AuditLogEntry(correlationId, eventType, service, occurredAt, null, null, parentCorrelationId,
                userId, roles, authenticationResult, httpStatus.asInt(), durationMs.asLong());
    }

    private static AuditLogEntry reject(String reason) {
        log.warn("Auditoría central: se descarta un mensaje mal formado ({}).", reason);
        return null;
    }

    private static boolean present(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    /** Campo opcional: ausente o {@code null} da {@code null}; si está, debe ser un texto válido. */
    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual() || !present(value.asText(), MAX_ID_LENGTH)) {
            throw new IllegalArgumentException(field);
        }
        return value.asText();
    }

    /** {@code roles} opcional: un array de textos, guardado como array JSON. */
    private String optionalRoles(JsonNode node) {
        JsonNode value = node.get("roles");
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isArray()) {
            throw new IllegalArgumentException("roles");
        }
        List<String> roles = new ArrayList<>();
        for (JsonNode role : value) {
            if (!role.isTextual() || role.asText().isBlank()) {
                throw new IllegalArgumentException("roles");
            }
            roles.add(role.asText());
        }
        try {
            return objectMapper.writeValueAsString(roles);
        } catch (IOException exception) {
            throw new IllegalArgumentException("roles");
        }
    }
}
