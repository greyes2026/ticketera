package com.ticketera.bitacora.audit;

import com.ticketera.bitacora.audit.IncompleteRequestFinder.IncompleteRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Informa en el log las solicitudes incompletas (tarea 4.4), una vez por solicitud mientras el proceso viva. En
 * cada revisión reconcilia todas las incompletas actuales con los {@code correlationId} ya informados, sin cursor
 * temporal: una INICIADA cuya inserción se confirma después de una revisión aparece en la siguiente, cualquiera
 * sea su {@code created_at}. Se olvidan los IDs que dejaron de estar incompletos (llegó su CIERRE). Al reiniciar se
 * vuelven a informar las que sigan incompletas. Detalla hasta {@link #MAX_DETAILED} por revisión; el resto queda
 * pendiente, sin marcarse como informado, para las revisiones siguientes. Solo lee la bitácora: no altera
 * respuestas ni registros. Los avisos no incluyen cuerpos, credenciales ni query string (la bitácora no los guarda).
 */
@Component
public class IncompleteRequestReporter {

    private static final Logger log = LoggerFactory.getLogger(IncompleteRequestReporter.class);
    /** Detalle por solicitud hasta este máximo por revisión; el resto se difiere a la revisión siguiente. */
    static final int MAX_DETAILED = 50;

    private final IncompleteRequestFinder finder;
    private final Set<String> reported = new HashSet<>();

    public IncompleteRequestReporter(IncompleteRequestFinder finder) {
        this.finder = finder;
    }

    /** Revisa con la hora de la base de datos. */
    public List<IncompleteRequest> report() {
        return report(finder.databaseNow());
    }

    /**
     * @return las solicitudes detalladas (y desde ahora informadas) en esta revisión. Si la lectura falla, la
     * excepción se propaga sin cambiar el estado y la próxima revisión vuelve a reconciliar todo.
     */
    synchronized List<IncompleteRequest> report(OffsetDateTime now) {
        List<IncompleteRequest> incomplete = finder.findIncomplete(now);
        Set<String> current = new HashSet<>();
        incomplete.forEach(request -> current.add(request.correlationId()));
        reported.retainAll(current);

        List<IncompleteRequest> pending = incomplete.stream()
                .filter(request -> !reported.contains(request.correlationId())).toList();
        List<IncompleteRequest> detailed = pending.stream().limit(MAX_DETAILED).toList();
        if (!pending.isEmpty()) {
            log.warn("Auditoría: {} solicitud(es) incompleta(s) sin informar: INICIADA sin CIERRE después de {}. "
                    + "No implica que la operación haya fallado.", pending.size(), finder.threshold());
            detailed.forEach(request -> log.warn(
                    "Auditoría: solicitud incompleta (correlationId={}, service={}, method={}, path={}, "
                            + "occurredAt={}).", request.correlationId(), request.service(), request.method(),
                    request.path(), DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                            request.occurredAt().atZoneSameInstant(AuditEvents.OFFSET).toOffsetDateTime())));
            if (pending.size() > MAX_DETAILED) {
                log.warn("Auditoría: {} solicitud(es) incompleta(s) más sin detalle; se detallarán en la próxima "
                        + "revisión.", pending.size() - MAX_DETAILED);
            }
        }
        detailed.forEach(request -> reported.add(request.correlationId()));
        return detailed;
    }
}
