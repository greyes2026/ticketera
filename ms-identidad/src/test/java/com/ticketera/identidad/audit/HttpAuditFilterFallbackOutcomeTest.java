package com.ticketera.identidad.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Outcome;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Reason;
import com.ticketera.identidad.audit.AuditFallbackPublisher.Result;
import com.ticketera.identidad.common.CorrelationIdFilter;
import com.ticketera.identidad.security.PublicEndpoints;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B1, etapa 2b, paso 2: efecto HTTP de cada resultado del respaldo con plazo, con la outbox fallando y sin bloqueo
 * conocido. INICIADA solo continúa con {@code CONFIRMADA}; si no, 503 sin ejecutar la cadena y sin CIERRE. Un CIERRE
 * no confirmado conserva la respuesta original. Cada evento se publica una sola vez y nunca por el camino anterior.
 */
class HttpAuditFilterFallbackOutcomeTest {

    private static final String CORRELATION_ID = "corr-1";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AuditOutboxWriter outboxWriter = mock(AuditOutboxWriter.class);
    private final AuditDirectPublisher directPublisher = mock(AuditDirectPublisher.class);
    private final AuditPublishConnectionState connectionState = mock(AuditPublishConnectionState.class);
    private final AuditFallbackPublisher fallbackPublisher = mock(AuditFallbackPublisher.class);
    private final FilterChain chain = mock(FilterChain.class);
    private HttpAuditFilter filter;

    @BeforeEach
    void setUp() {
        doThrow(new QueryTimeoutException("límite de la sentencia")).when(outboxWriter)
                .insert(anyString(), anyString(), anyString());
        when(fallbackPublisher.isEnabled()).thenReturn(true);
        AuditRecorder recorder = new AuditRecorder(outboxWriter, directPublisher, connectionState, fallbackPublisher);
        filter = newFilter(new AuditEvents(objectMapper), recorder);
    }

    @ParameterizedTest
    @EnumSource(Reason.class)
    void iniciadaSoloContinuaSiEstaConfirmada(Reason reason) throws Exception {
        when(fallbackPublisher.publish(eq(CORRELATION_ID), eq(AuditEvents.STARTED), anyString()))
                .thenReturn(new Result(reason.outcome(), reason));
        when(fallbackPublisher.publish(eq(CORRELATION_ID), eq(AuditEvents.CLOSED), anyString()))
                .thenReturn(new Result(Outcome.CONFIRMADA, Reason.ACK));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request(), response, chain);

        verify(fallbackPublisher, times(1)).publish(eq(CORRELATION_ID), eq(AuditEvents.STARTED), anyString());
        if (reason.outcome() == Outcome.CONFIRMADA) {
            verify(chain).doFilter(any(), any());
            verify(fallbackPublisher).publish(eq(CORRELATION_ID), eq(AuditEvents.CLOSED), anyString());
        } else {
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(response.getContentAsString()).contains(HttpAuditFilter.UNAVAILABLE_CODE, CORRELATION_ID);
            verify(chain, never()).doFilter(any(), any());
            verify(fallbackPublisher, never()).publish(anyString(), eq(AuditEvents.CLOSED), anyString());
        }
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());
    }

    @ParameterizedTest
    @EnumSource(Reason.class)
    void cierreConservaLaRespuestaOriginalConCualquierResultado(Reason reason) throws Exception {
        when(fallbackPublisher.publish(eq(CORRELATION_ID), eq(AuditEvents.STARTED), anyString()))
                .thenReturn(new Result(Outcome.CONFIRMADA, Reason.ACK));
        when(fallbackPublisher.publish(eq(CORRELATION_ID), eq(AuditEvents.CLOSED), anyString()))
                .thenReturn(new Result(reason.outcome(), reason));
        doAnswer(invocation -> {
            MockHttpServletResponse response = invocation.getArgument(1);
            response.setStatus(202);
            response.getWriter().write("respuesta original");
            return null;
        }).when(chain).doFilter(any(), any());
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request(), response, chain);

        assertThat(response.getStatus()).isEqualTo(202);
        assertThat(response.getContentAsString()).isEqualTo("respuesta original");
        verify(chain, times(1)).doFilter(any(), any());
        verify(fallbackPublisher, times(1)).publish(eq(CORRELATION_ID), eq(AuditEvents.CLOSED), anyString());
        verify(directPublisher, never()).publish(anyString(), anyString(), anyString());
    }

    private static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/recurso");
        request.setAttribute(CorrelationIdFilter.ATTRIBUTE, CORRELATION_ID);
        return request;
    }

    private HttpAuditFilter newFilter(AuditEvents events, AuditRecorder recorder) {
        return new HttpAuditFilter(events, recorder, new PublicEndpoints(), objectMapper);
    }
}
