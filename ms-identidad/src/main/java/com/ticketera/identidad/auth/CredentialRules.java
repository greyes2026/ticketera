package com.ticketera.identidad.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Reglas contractuales de correo y contraseña compartidas por registro y login.
 */
final class CredentialRules {

    static final int MAX_EMAIL_LENGTH = 254;
    static final int MAX_PASSWORD_BYTES = 72;

    private CredentialRules() {
    }

    /**
     * Quita espacios externos y convierte a minúsculas. Devuelve {@code null} si el
     * correo es nulo o no cumple las reglas sintácticas.
     */
    static String normalizeEmail(String input) {
        if (input == null) {
            return null;
        }
        String email = input.strip().toLowerCase(Locale.ROOT);
        int atIndex = email.indexOf('@');
        if (email.length() > MAX_EMAIL_LENGTH
                || atIndex <= 0
                || atIndex != email.lastIndexOf('@')
                || atIndex == email.length() - 1
                || email.codePoints().anyMatch(Character::isWhitespace)) {
            return null;
        }
        return email;
    }

    static boolean exceedsMaxPasswordBytes(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES;
    }
}
