package com.ticketera.bitacora.audit;

import com.ticketera.bitacora.config.SecurityConfig;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Consulta administrativa de solo lectura de la bitácora (tarea 4.3, contratos-v2.md, "Consulta administrativa").
 * La autenticación JWT y el rol {@code ADMINISTRADOR} los exige {@link SecurityConfig} antes de llegar aquí.
 */
@RestController
public class AuditLogQueryController {

    /** Respuesta 200: eventos independientes y metadatos de la página y del conjunto completo. */
    public record AuditLogPageResponse(List<Map<String, Object>> content, int page, int size, long totalElements,
                                       long totalPages) {
    }

    private final AuditLogQueryRepository repository;

    public AuditLogQueryController(AuditLogQueryRepository repository) {
        this.repository = repository;
    }

    @GetMapping(SecurityConfig.AUDIT_LOGS_PATH)
    public AuditLogPageResponse search(@RequestParam MultiValueMap<String, String> parameters) {
        AuditLogQuery query = AuditLogQuery.parse(parameters);
        AuditLogQueryRepository.Page page = repository.find(query);
        long totalPages = (page.totalElements() + query.size() - 1) / query.size();
        return new AuditLogPageResponse(page.content(), query.page(), query.size(), page.totalElements(),
                totalPages);
    }
}
