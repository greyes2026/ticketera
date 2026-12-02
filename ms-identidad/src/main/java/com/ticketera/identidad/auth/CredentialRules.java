package com.ticketera.identidad.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Reglas contractuales de correo y contraseña compartidas por registro y login.
 */
final class CredentialRules {

    static final int MAX_EMAIL_LENGTH = 254;
    static final int MAX_PASSWORD_BYTES = 72;
    static final int MIN_NEW_PASSWORD_CHARS = 8;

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

    /**
     * Reglas de contraseña para crear una cuenta, usadas por el aprovisionamiento del Administrador
     * inicial: al menos 8 puntos de código y como máximo 72 bytes UTF-8, con el valor exacto, sin
     * recortarlo ni normalizarlo. Replica la validación de {@code RegistrationService}, que no llama a
     * este método; la equivalencia se verifica en {@code NewPasswordRulesEquivalenceTest}.
     */
    static boolean meetsNewPasswordRules(String password) {
        return password != null
                && password.codePointCount(0, password.length()) >= MIN_NEW_PASSWORD_CHARS
                && !exceedsMaxPasswordBytes(password);
    }
}
