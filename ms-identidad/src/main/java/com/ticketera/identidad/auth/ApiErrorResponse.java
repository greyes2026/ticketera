package com.ticketera.identidad.auth;

public record ApiErrorResponse(String code, String message, String correlationId) {
}
