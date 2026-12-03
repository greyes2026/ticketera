package com.ticketera.bitacora.audit;

import org.springframework.util.MultiValueMap;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Parámetros validados de {@code GET /api/v1/admin/audit-logs} (contratos-v2.md, "Consulta administrativa").
 * <ul>
 *   <li>{@code page} y {@code size}: obligatorios, enteros positivos ({@code page} empieza en 1), sin máximo.</li>
 *   <li>{@code from} y {@code to}: opcionales, inclusivos, ISO 8601 con desplazamiento explícito
 *       ({@code Z} incluido); {@code from} no puede ser posterior a {@code to}.</li>
 *   <li>{@code service}: uno de los servicios emisores; {@code httpStatus}: entero de 100 a 599;
 *       {@code userId} y {@code correlationId}: texto no vacío.</li>
 * </ul>
 * Un parámetro del contrato repetido o vacío es inválido; los parámetros que el contrato no define se ignoran.
 *
 * @param from          {@code null} si no se filtra
 * @param to            {@code null} si no se filtra
 * @param service       {@code null} si no se filtra
 * @param httpStatus    {@code null} si no se filtra
 * @param userId        {@code null} si no se filtra
 * @param correlationId {@code null} si no se filtra
 */
public record AuditLogQuery(int page, int size, OffsetDateTime from, OffsetDateTime to, String service,
                            Integer httpStatus, String userId, String correlationId) {

    private static final Pattern POSITIVE_INTEGER = Pattern.compile("\\d{1,10}");
    private static final Pattern HTTP_STATUS = Pattern.compile("\\d{3}");

    /** @throws InvalidAuditQueryException si un filtro o parámetro es inválido */
    public static AuditLogQuery parse(MultiValueMap<String, String> parameters) {
        int page = positiveInteger(single(parameters, "page"), "page");
        int size = positiveInteger(single(parameters, "size"), "size");
        OffsetDateTime from = dateTime(single(parameters, "from"), "from");
        OffsetDateTime to = dateTime(single(parameters, "to"), "to");
        if (from != null && to != null && from.isAfter(to)) {
            throw new InvalidAuditQueryException("from posterior a to");
        }
        String service = text(single(parameters, "service"), "service");
        if (service != null && !AuditEventConsumer.SERVICES.contains(service)) {
            throw new InvalidAuditQueryException("service desconocido");
        }
        Integer httpStatus = httpStatus(single(parameters, "httpStatus"));
        String userId = text(single(parameters, "userId"), "userId");
        String correlationId = text(single(parameters, "correlationId"), "correlationId");
        return new AuditLogQuery(page, size, from, to, service, httpStatus, userId, correlationId);
    }

    /** Filas a saltear; en {@code long} para que una página alta no desborde. */
    public long offset() {
        return (long) (page - 1) * size;
    }

    private static String single(MultiValueMap<String, String> parameters, String name) {
        List<String> values = parameters.get(name);
        if (values == null || values.isEmpty()) {
            return null;
        }
        if (values.size() > 1) {
            throw new InvalidAuditQueryException(name + " repetido");
        }
        return values.get(0) == null ? "" : values.get(0);
    }

    private static int positiveInteger(String value, String name) {
        if (value == null) {
            throw new InvalidAuditQueryException(name + " ausente");
        }
        if (!POSITIVE_INTEGER.matcher(value).matches()) {
            throw new InvalidAuditQueryException(name + " no es un entero positivo");
        }
        long parsed = Long.parseLong(value);
        if (parsed < 1 || parsed > Integer.MAX_VALUE) {
            throw new InvalidAuditQueryException(name + " fuera de rango");
        }
        return (int) parsed;
    }

    private static OffsetDateTime dateTime(String value, String name) {
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        } catch (DateTimeParseException exception) {
            throw new InvalidAuditQueryException(name + " sin ISO 8601 con desplazamiento");
        }
    }

    private static Integer httpStatus(String value) {
        if (value == null) {
            return null;
        }
        if (!HTTP_STATUS.matcher(value).matches()) {
            throw new InvalidAuditQueryException("httpStatus inválido");
        }
        int status = Integer.parseInt(value);
        if (status < 100 || status > 599) {
            throw new InvalidAuditQueryException("httpStatus fuera de rango");
        }
        return status;
    }

    private static String text(String value, String name) {
        if (value == null) {
            return null;
        }
        if (value.isBlank()) {
            throw new InvalidAuditQueryException(name + " vacío");
        }
        return value;
    }
}
