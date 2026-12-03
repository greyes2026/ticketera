package com.ticketera.bitacora.audit;

/**
 * Filtros o parámetros inválidos en la consulta administrativa: 400 INVALID_REQUEST. El motivo queda solo para
 * diagnóstico interno; la respuesta no lo incluye.
 */
public class InvalidAuditQueryException extends RuntimeException {

    public InvalidAuditQueryException(String reason) {
        super(reason);
    }
}
