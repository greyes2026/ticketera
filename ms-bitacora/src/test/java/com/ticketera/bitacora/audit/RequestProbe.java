package com.ticketera.bitacora.audit;

import com.ticketera.bitacora.common.CorrelationIdFilter;
import jakarta.servlet.Filter;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Filtro de prueba ubicado justo después de la auditoría y antes de la cadena de seguridad. Registra si la
 * solicitud llegó a esa etapa y si INICIADA ya estaba persistido; en {@value #FAILING_PATH} lanza una excepción
 * no controlada.
 */
@TestConfiguration
class RequestProbe {

    static final String FAILING_PATH = "/prueba/excepcion";
    static final AtomicInteger REACHED = new AtomicInteger();
    static final AtomicReference<Boolean> STARTED_PERSISTED_BEFORE_SECURITY = new AtomicReference<>();

    static void reset() {
        REACHED.set(0);
        STARTED_PERSISTED_BEFORE_SECURITY.set(null);
    }

    @Bean
    FilterRegistrationBean<Filter> requestProbeFilter(JdbcTemplate jdbcTemplate) {
        Filter filter = (request, response, chain) -> {
            REACHED.incrementAndGet();
            String correlationId = CorrelationIdFilter.currentCorrelationId(
                    (jakarta.servlet.http.HttpServletRequest) request);
            Integer started;
            try {
                started = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM audit_outbox WHERE correlation_id = ? AND event_type = 'INICIADA'",
                        Integer.class, correlationId);
            } catch (org.springframework.dao.DataAccessException outboxUnavailable) {
                // Pruebas con la outbox fuera de servicio: el INICIADA no está en la tabla local.
                started = null;
            }
            STARTED_PERSISTED_BEFORE_SECURITY.set(started != null && started == 1);
            if (FAILING_PATH.equals(((jakarta.servlet.http.HttpServletRequest) request).getRequestURI())) {
                throw new IllegalStateException("fallo simulado en la solicitud");
            }
            chain.doFilter(request, response);
        };
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
        return registration;
    }
}
