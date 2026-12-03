package com.ticketera.bitacora.audit;

import com.ticketera.bitacora.audit.IncompleteRequestFinder.IncompleteRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Informa en el log, una sola vez por solicitud, las solicitudes que pasaron a incompletas desde la revisión
 * anterior (tarea 4.4). Recuerda en memoria el instante de la última revisión: la primera revisión después de
 * iniciar informa todas las incompletas existentes. No altera respuestas ni registros: solo lee la bitácora.
 * Los avisos no incluyen cuerpos, credenciales ni query string (la bitácora no los guarda).
 */
@Component
public class IncompleteRequestReporter {

    private static final Logger log = LoggerFactory.getLogger(IncompleteRequestReporter.class);
    /** Detalle por solicitud hasta este máximo por revisión; el resto se resume en una línea. */
    static final int MAX_DETAILED = 50;

    private final IncompleteRequestFinder finder;
    private OffsetDateTime previousCheck;

    public IncompleteRequestReporter(IncompleteRequestFinder finder) {
        this.finder = finder;
    }

    /** Revisa con la hora de la base de datos. */
    public List<IncompleteRequest> report() {
        return report(finder.databaseNow());
    }

    /**
     * @return las solicitudes informadas en esta revisión. Si la lectura falla, la excepción se propaga y la
     * próxima revisión vuelve a cubrir el mismo período.
     */
    synchronized List<IncompleteRequest> report(OffsetDateTime now) {
        List<IncompleteRequest> found = finder.findNewlyIncomplete(previousCheck, now);
        if (!found.isEmpty()) {
            log.warn("Auditoría: {} solicitud(es) incompleta(s) nueva(s): INICIADA sin CIERRE después de {}. "
                    + "No implica que la operación haya fallado.", found.size(), finder.threshold());
            found.stream().limit(MAX_DETAILED).forEach(request -> log.warn(
                    "Auditoría: solicitud incompleta (correlationId={}, service={}, method={}, path={}, "
                            + "occurredAt={}).", request.correlationId(), request.service(), request.method(),
                    request.path(), DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                            request.occurredAt().atZoneSameInstant(AuditEvents.OFFSET).toOffsetDateTime())));
            if (found.size() > MAX_DETAILED) {
                log.warn("Auditoría: {} solicitud(es) incompleta(s) más sin detalle; se pueden consultar en la "
                        + "bitácora por correlationId.", found.size() - MAX_DETAILED);
            }
        }
        previousCheck = now;
        return found;
    }
}
