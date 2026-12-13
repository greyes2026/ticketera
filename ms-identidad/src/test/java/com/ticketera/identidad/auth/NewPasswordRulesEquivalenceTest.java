package com.ticketera.identidad.auth;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * El aprovisionamiento del Administrador inicial valida la contraseña con
 * {@link CredentialRules#meetsNewPasswordRules(String)}; el registro, con su propia validación en
 * {@link RegistrationService}. Esta prueba exige que ambos acepten y rechacen exactamente las mismas
 * contraseñas, sin cambiar el comportamiento del registro.
 */
class NewPasswordRulesEquivalenceTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("passwords")
    void aprovisionamientoYRegistroAceptanLasMismasContrasenas(String caso, String password, boolean expected) {
        boolean provisioning = CredentialRules.meetsNewPasswordRules(password);
        boolean registration = registrationAccepts(password);

        assertThat(provisioning).as("aprovisionamiento").isEqualTo(expected);
        assertThat(registration).as("registro").isEqualTo(expected);
    }

    static Stream<Arguments> passwords() {
        String emoji = "😀"; // U+1F600: 1 punto de código, 2 unidades UTF-16, 4 bytes UTF-8
        String eAcute = "é";      // 2 puntos de código (letra + acento combinado), 3 bytes UTF-8
        return Stream.of(
                Arguments.of("ausente", null, false),
                Arguments.of("vacía", "", false),
                Arguments.of("7 caracteres", "clave12", false),
                Arguments.of("8 caracteres", "clave123", true),
                Arguments.of("8 espacios (no se recorta)", " ".repeat(8), true),
                Arguments.of("7 caracteres con espacios externos", " clave ", false),
                Arguments.of("8 caracteres con espacios externos", " clave1 ", true),
                Arguments.of("72 bytes ASCII", "a".repeat(72), true),
                Arguments.of("73 bytes ASCII", "a".repeat(73), false),
                Arguments.of("36 ñ = 72 bytes", "ñ".repeat(36), true),
                Arguments.of("36 ñ + 1 = 73 bytes", "ñ".repeat(36) + "a", false),
                Arguments.of("7 emoji = 7 puntos de código (14 unidades UTF-16)", emoji.repeat(7), false),
                Arguments.of("8 emoji = 8 puntos de código, 32 bytes", emoji.repeat(8), true),
                Arguments.of("18 emoji = 72 bytes", emoji.repeat(18), true),
                Arguments.of("19 emoji = 76 bytes", emoji.repeat(19), false),
                Arguments.of("4 é combinadas = 8 puntos de código", eAcute.repeat(4), true),
                Arguments.of("3 é combinadas = 6 puntos de código", eAcute.repeat(3), false));
    }

    /** Registro real con repositorio y codificador simulados: acepta si no lanza InvalidRegistrationException. */
    private static boolean registrationAccepts(String password) {
        UserRepository repository = mock(UserRepository.class);
        when(repository.existsByEmail(anyString())).thenReturn(false);
        when(repository.saveAndFlush(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(any())).thenReturn("hash");

        try {
            new RegistrationService(repository, encoder)
                    .register(new RegisterRequest("persona@example.test", password));
            return true;
        } catch (InvalidRegistrationException exception) {
            return false;
        }
    }

    static {
        // Comprobación de los supuestos de bytes de los casos (fallaría la carga de la clase si cambiaran).
        if ("ñ".repeat(36).getBytes(StandardCharsets.UTF_8).length != 72
                || "😀".repeat(18).getBytes(StandardCharsets.UTF_8).length != 72) {
            throw new IllegalStateException("Supuestos de bytes UTF-8 de la prueba incorrectos");
        }
    }
}
