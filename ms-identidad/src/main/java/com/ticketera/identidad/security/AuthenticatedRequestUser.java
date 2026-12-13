package com.ticketera.identidad.security;

import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

/**
 * Usuario autenticado por JWT en la solicitud actual. Se guarda como atributo de la solicitud porque
 * la auditoría registra el CIERRE fuera de la cadena de seguridad, cuando su contexto ya se limpió.
 */
public record AuthenticatedRequestUser(String userId, List<String> roles) {

    static final String ATTRIBUTE = AuthenticatedRequestUser.class.getName();

    public static AuthenticatedRequestUser from(HttpServletRequest request) {
        Object value = request.getAttribute(ATTRIBUTE);
        return value instanceof AuthenticatedRequestUser user ? user : null;
    }

    void storeIn(HttpServletRequest request) {
        request.setAttribute(ATTRIBUTE, this);
    }
}
