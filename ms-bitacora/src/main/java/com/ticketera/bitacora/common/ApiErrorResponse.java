package com.ticketera.bitacora.common;

public record ApiErrorResponse(String code, String message, String correlationId) {
}
