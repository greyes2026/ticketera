package com.ticketera.identidad.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * B1, etapa 2b: publicación directa de respaldo con un plazo único para quien la pide. Es opcional: sin
 * {@code audit.direct-publish.fallback-timeout}, {@code fallback-max-concurrent} y {@code fallback-max-pending} (las
 * tres o ninguna) no se crea el pool y {@link #isEnabled()} es {@code false}.
 *
 * <p>Dos cotas: a lo sumo {@code fallback-max-concurrent} trabajadores (pool sin cola) y a lo sumo
 * {@code fallback-max-pending} publicaciones con cupo tomado. El cupo se toma antes de entregar la tarea. Si nunca
 * se llamó a {@code send}, se libera enseguida; una vez llamado, se libera solo al completarse el futuro de la
 * {@link CorrelationData} (ack, nack o cierre del canal), aunque {@code send} falle o el canal figure cerrado.
 * Spring registra el pendiente antes de escribir y no ofrece otra evidencia de que lo haya quitado, así que un cupo
 * cuyo futuro no se completa queda retenido indefinidamente y la capacidad del respaldo puede agotarse.
 *
 * <p>Un único vencimiento acota las dos esperas del llamante: primero el resultado del trabajador y, solo si envió,
 * la confirmación por el tiempo restante. El trabajador no espera la confirmación ni se interrumpe. Que venza el
 * plazo no significa que el evento no se haya publicado.
 */
@Component
public class AuditFallbackPublisher implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(AuditFallbackPublisher.class);

    static final Duration MIN_TIMEOUT = Duration.ofMillis(1);
    static final Duration MAX_TIMEOUT = Duration.ofMillis(Integer.MAX_VALUE);
    static final String ALL_OR_NONE = "audit.direct-publish.fallback-timeout, fallback-max-concurrent y "
            + "fallback-max-pending se configuran las tres juntas o ninguna.";
    static final String TIMEOUT_OUT_OF_RANGE =
            "audit.direct-publish.fallback-timeout debe estar entre 1 ms y 2147483647 ms, inclusive.";
    static final String MAX_CONCURRENT_OUT_OF_RANGE =
            "audit.direct-publish.fallback-max-concurrent debe ser un entero positivo.";
    static final String MAX_PENDING_OUT_OF_RANGE =
            "audit.direct-publish.fallback-max-pending debe ser un entero positivo.";

    /** Resultado para el llamante. */
    public enum Outcome { OMITIDA, CONFIRMADA, NO_CONFIRMADA }

    /** Motivo del resultado; cada motivo pertenece a un único resultado. */
    public enum Reason {
        SIN_TRABAJADOR(Outcome.OMITIDA),
        SIN_CUPO(Outcome.OMITIDA),
        PLAZO_VENCIDO_ANTES_DEL_ENVIO(Outcome.OMITIDA),
        ERROR_DE_CONEXION_O_CANAL(Outcome.OMITIDA),
        CANAL_CERRADO_ANTES_DEL_ENVIO(Outcome.OMITIDA),
        ACK(Outcome.CONFIRMADA),
        SIN_RUTA(Outcome.NO_CONFIRMADA),
        NACK_DEL_BROKER(Outcome.NO_CONFIRMADA),
        VENCIDA_SIN_CONFIRMACION(Outcome.NO_CONFIRMADA),
        CANAL_CERRADO(Outcome.NO_CONFIRMADA),
        ERROR_DE_ENVIO(Outcome.NO_CONFIRMADA);

        private final Outcome outcome;

        Reason(Outcome outcome) {
            this.outcome = outcome;
        }

        public Outcome outcome() {
            return outcome;
        }
    }

    /** Resultado y motivo de un respaldo. */
    public record Result(Outcome outcome, Reason reason) {
        static Result of(Reason reason) {
            return new Result(reason.outcome(), reason);
        }
    }

    private enum State { PENDIENTE, ENVIANDO, ABANDONADA, DESCARTADA }

    /** Lo que informa el trabajador: no envió (con motivo), envió, o {@code send} lanzó una excepción. */
    private record Dispatch(Reason notSent, RuntimeException sendFailure) {
        static final Dispatch SENT = new Dispatch(null, null);
    }

    private final RabbitTemplate rabbitTemplate;
    private final long timeoutNanos;
    private final ThreadPoolExecutor executor;
    private final Semaphore permits;
    private final AtomicInteger releases = new AtomicInteger();

    @Autowired
    public AuditFallbackPublisher(RabbitTemplate rabbitTemplate,
                                  @Value("${audit.direct-publish.fallback-timeout:#{null}}") Duration timeout,
                                  @Value("${audit.direct-publish.fallback-max-concurrent:#{null}}")
                                  Integer maxConcurrent,
                                  @Value("${audit.direct-publish.fallback-max-pending:#{null}}") Integer maxPending) {
        this.rabbitTemplate = rabbitTemplate;
        int configured = (timeout == null ? 0 : 1) + (maxConcurrent == null ? 0 : 1) + (maxPending == null ? 0 : 1);
        if (configured == 0) {
            this.timeoutNanos = 0;
            this.executor = null;
            this.permits = null;
            return;
        }
        if (configured != 3) {
            throw new IllegalStateException(ALL_OR_NONE);
        }
        // Se compara la Duration antes de convertirla, para que un valor enorme no desborde.
        if (timeout.compareTo(MIN_TIMEOUT) < 0 || timeout.compareTo(MAX_TIMEOUT) > 0) {
            throw new IllegalStateException(TIMEOUT_OUT_OF_RANGE);
        }
        if (maxConcurrent < 1) {
            throw new IllegalStateException(MAX_CONCURRENT_OUT_OF_RANGE);
        }
        if (maxPending < 1) {
            throw new IllegalStateException(MAX_PENDING_OUT_OF_RANGE);
        }
        this.timeoutNanos = timeout.toNanos();
        this.permits = new Semaphore(maxPending);
        this.executor = new ThreadPoolExecutor(0, maxConcurrent, 60, TimeUnit.SECONDS, new SynchronousQueue<>(),
                workerThreads(), new ThreadPoolExecutor.AbortPolicy());
    }

    public boolean isEnabled() {
        return executor != null;
    }

    /**
     * Publica el evento con el plazo configurado. Vuelve a lo sumo al vencer el plazo, o antes si no hay cupo ni
     * trabajador, si el trabajador informa que no envió o si {@code send} falló.
     */
    public Result publish(String correlationId, String eventType, String payload) {
        if (!isEnabled()) {
            throw new IllegalStateException("El respaldo con plazo no está configurado.");
        }
        long deadline = System.nanoTime() + timeoutNanos;
        if (!permits.tryAcquire()) {
            return omitted(Reason.SIN_CUPO, correlationId, eventType);
        }
        Task task = new Task(correlationId, eventType, payload, deadline);
        try {
            executor.execute(task);
        } catch (RejectedExecutionException exception) {
            task.release();
            return omitted(Reason.SIN_TRABAJADOR, correlationId, eventType);
        }

        Dispatch dispatch;
        try {
            dispatch = task.dispatch.get(remaining(deadline), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | InterruptedException | ExecutionException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            if (task.state.compareAndSet(State.PENDIENTE, State.ABANDONADA)) {
                task.release();
                return omitted(Reason.PLAZO_VENCIDO_ANTES_DEL_ENVIO, correlationId, eventType);
            }
            if (task.state.get() == State.DESCARTADA) {
                return omitted(task.discardReason, correlationId, eventType);
            }
            return uncertainTimeout(task);
        }
        if (dispatch.notSent() != null) {
            return omitted(dispatch.notSent(), correlationId, eventType);
        }
        if (dispatch.sendFailure() != null) {
            task.callerReturned.set(true);
            log.warn("Auditoría: falló el envío de {} (correlationId={}, motivo={}, causa={}); resultado incierto, el "
                            + "cupo queda retenido hasta que se resuelva la confirmación (cupos disponibles={}).",
                    eventType, correlationId, Reason.ERROR_DE_ENVIO, dispatch.sendFailure().getClass().getSimpleName(),
                    permits.availablePermits());
            return Result.of(Reason.ERROR_DE_ENVIO);
        }

        CorrelationData.Confirm confirm;
        try {
            confirm = task.correlation.getFuture().get(remaining(deadline), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | InterruptedException | ExecutionException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return uncertainTimeout(task);
        }
        return confirmed(task, confirm);
    }

    private Result uncertainTimeout(Task task) {
        task.callerReturned.set(true);
        log.warn("Auditoría: sin confirmación de {} dentro del plazo (correlationId={}, motivo={}); resultado "
                + "incierto, el evento pudo haberse publicado.", task.eventType, task.correlationId,
                Reason.VENCIDA_SIN_CONFIRMACION);
        return Result.of(Reason.VENCIDA_SIN_CONFIRMACION);
    }

    private static Result confirmed(Task task, CorrelationData.Confirm confirm) {
        ReturnedMessage returned = task.correlation.getReturned();
        if (confirm.isAck() && returned == null) {
            return Result.of(Reason.ACK);
        }
        if (confirm.isAck()) {
            log.warn("Auditoría: el broker devolvió la publicación de {} sin ruta (correlationId={}, motivo={}, "
                    + "respuesta={}); no se enrutó a ninguna cola.", task.eventType, task.correlationId,
                    Reason.SIN_RUTA, returned.getReplyText());
            return Result.of(Reason.SIN_RUTA);
        }
        if (confirm.getReason() == null) {
            log.warn("Auditoría: el broker no confirmó la publicación de {} (correlationId={}, motivo={}); no se "
                    + "sabe si llegó a alguna cola.", task.eventType, task.correlationId, Reason.NACK_DEL_BROKER);
            return Result.of(Reason.NACK_DEL_BROKER);
        }
        log.warn("Auditoría: se cerró el canal antes de confirmar {} (correlationId={}, motivo={}, causa={}); "
                + "resultado incierto.", task.eventType, task.correlationId, Reason.CANAL_CERRADO, confirm.getReason());
        return Result.of(Reason.CANAL_CERRADO);
    }

    private static Result omitted(Reason reason, String correlationId, String eventType) {
        log.warn("Auditoría: se omite la publicación directa de {} (correlationId={}, motivo={}); no se envió.",
                eventType, correlationId, reason);
        return Result.of(reason);
    }

    private static long remaining(long deadline) {
        return Math.max(0, deadline - System.nanoTime());
    }

    /** Cupos libres; para las pruebas. */
    int availablePermits() {
        return permits.availablePermits();
    }

    /** Cantidad total de cupos liberados; para las pruebas. */
    int releases() {
        return releases.get();
    }

    @Override
    public void destroy() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private static ThreadFactory workerThreads() {
        AtomicInteger sequence = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, "auditoria-respaldo-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    /** Una publicación de respaldo: la ejecuta un trabajador y la espera el llamante. */
    private final class Task implements Runnable {

        private final String correlationId;
        private final String eventType;
        private final String payload;
        private final long deadline;
        private final CorrelationData correlation;
        private final AtomicReference<State> state = new AtomicReference<>(State.PENDIENTE);
        private final CompletableFuture<Dispatch> dispatch = new CompletableFuture<>();
        private final AtomicBoolean released = new AtomicBoolean();
        private final AtomicBoolean callerReturned = new AtomicBoolean();
        private volatile Reason discardReason;

        private Task(String correlationId, String eventType, String payload, long deadline) {
            this.correlationId = correlationId;
            this.eventType = eventType;
            this.payload = payload;
            this.deadline = deadline;
            this.correlation = AuditDirectPublisher.correlation(correlationId, eventType);
        }

        /** Libera el cupo una sola vez, sea quien sea el que llegue primero. */
        private void release() {
            if (released.compareAndSet(false, true)) {
                releases.incrementAndGet();
                permits.release();
            }
        }

        /** El trabajador decide no enviar; solo lo informa si ganó el estado al llamante. */
        private boolean discard(Reason reason) {
            discardReason = reason;
            if (state.compareAndSet(State.PENDIENTE, State.DESCARTADA)) {
                release();
                dispatch.complete(new Dispatch(reason, null));
                return true;
            }
            return false;
        }

        @Override
        public void run() {
            try {
                rabbitTemplate.invoke(operations -> {
                    boolean open;
                    try {
                        open = operations.execute(channel -> channel).isOpen();
                    } catch (RuntimeException exception) {
                        discard(Reason.ERROR_DE_CONEXION_O_CANAL);
                        return null;
                    }
                    // Se comprueba con la conexión y el canal ya obtenidos, justo antes de enviar.
                    if (System.nanoTime() - deadline >= 0) {
                        discard(Reason.PLAZO_VENCIDO_ANTES_DEL_ENVIO);
                        return null;
                    }
                    if (!open) {
                        discard(Reason.CANAL_CERRADO_ANTES_DEL_ENVIO);
                        return null;
                    }
                    if (!state.compareAndSet(State.PENDIENTE, State.ENVIANDO)) {
                        return null;
                    }
                    // Desde aquí el cupo solo se libera al completarse el futuro de la confirmación.
                    correlation.getFuture().whenComplete((confirm, failure) -> onConfirmation(confirm));
                    Message message = AuditDirectPublisher.message(payload);
                    try {
                        operations.send(AuditDirectPublisher.EXCHANGE, AuditDirectPublisher.ROUTING_KEY, message,
                                correlation);
                    } catch (RuntimeException exception) {
                        dispatch.complete(new Dispatch(null, exception));
                        return null;
                    }
                    dispatch.complete(Dispatch.SENT);
                    return null;
                });
            } catch (RuntimeException exception) {
                // Falló la conexión o el canal antes del callback, o el cierre posterior a un envío ya informado.
                discard(Reason.ERROR_DE_CONEXION_O_CANAL);
            } finally {
                // Ante un Error, el llamante igual recibe un resultado: si ya se envió, es incierto.
                if (!dispatch.isDone()) {
                    if (state.get() == State.ENVIANDO) {
                        dispatch.complete(new Dispatch(null, new IllegalStateException("envío interrumpido")));
                    } else {
                        discard(Reason.ERROR_DE_CONEXION_O_CANAL);
                    }
                }
            }
        }

        private void onConfirmation(CorrelationData.Confirm confirm) {
            release();
            if (callerReturned.get()) {
                log.info("Auditoría: confirmación tardía de {} (correlationId={}, ack={}, devuelto={}).", eventType,
                        correlationId, confirm != null && confirm.isAck(), correlation.getReturned() != null);
            }
        }
    }
}
