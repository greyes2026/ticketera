package com.ticketera.bitacora.security;

import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

/**
 * Usuario autenticado por JWT en la solicitud actual, guardado como atributo de la request para el CIERRE de
 * auditoría, que se registra fuera de la cadena de seguridad. En la tarea 4.1 Bitácora todavía no autentica
 * (la validación JWT de la consulta administrativa corresponde a la 4.3), así que nunca se completa.
 */
public record AuthenticatedRequestUser(String userId, List<String> roles) {

    public static final String ATTRIBUTE = AuthenticatedRequestUser.class.getName();

    public static AuthenticatedRequestUser from(HttpServletRequest request) {
        Object value = request.getAttribute(ATTRIBUTE);
        return value instanceof AuthenticatedRequestUser user ? user : null;
    }
}
