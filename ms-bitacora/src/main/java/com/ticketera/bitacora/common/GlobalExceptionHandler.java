package com.ticketera.bitacora.common;

import com.ticketera.bitacora.audit.InvalidAuditQueryException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errores contractuales {code, message, correlationId} de los controladores de Bitácora. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    public static final String INVALID_REQUEST = "INVALID_REQUEST";
    public static final String INVALID_REQUEST_MESSAGE = "Solicitud inválida.";

    @ExceptionHandler(InvalidAuditQueryException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidQuery(HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ApiErrorResponse(INVALID_REQUEST,
                INVALID_REQUEST_MESSAGE, CorrelationIdFilter.currentCorrelationId(request)));
    }
}
