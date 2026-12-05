package com.ticketera.identidad.auth;

/**
 * Configuración del Administrador inicial ausente, inválida o en conflicto. Impide el inicio de
 * Identidad. El mensaje nombra la variable y la regla incumplida, nunca los valores configurados.
 */
public class InitialAdminConfigurationException extends IllegalStateException {

    public InitialAdminConfigurationException(String message) {
        super(message);
    }
}
