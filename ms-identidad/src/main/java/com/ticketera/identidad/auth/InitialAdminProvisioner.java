package com.ticketera.identidad.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Aprovisiona el Administrador inicial desde las variables de entorno {@code INITIAL_ADMIN_EMAIL} e
 * {@code INITIAL_ADMIN_PASSWORD}.
 *
 * <p>Los valores se leen tal cual de la fuente de variables de entorno, sin interpolar {@code ${…}}: un
 * valor que contenga esa secuencia no se altera ni provoca un error de resolución que lo incluya en el log.
 *
 * <p>Se ejecuta en {@link #afterSingletonsInstantiated()}: con Flyway y JPA ya inicializados, pero antes
 * de que el servidor web abra el puerto. Si falla, el contexto no termina de iniciar y no se aceptan
 * pedidos.
 *
 * <p>En una sola transacción, serializada entre instancias con un bloqueo consultivo de PostgreSQL:
 * <ul>
 *   <li>si ya existe un usuario con rol ADMINISTRADOR, se omite sin leer ni validar las variables;</li>
 *   <li>si no existe, ambas variables son obligatorias y se validan con las reglas de registro;</li>
 *   <li>si el correo normalizado ya pertenece a una cuenta, es un conflicto: no se modifica y no se inicia;</li>
 *   <li>si no, se crea la cuenta con un id generado, el hash de la contraseña y solo ADMINISTRADOR.</li>
 * </ul>
 * Ni la contraseña ni el correo configurados se registran en logs ni en mensajes de error.
 */
@Component
public class InitialAdminProvisioner implements SmartInitializingSingleton {

    /** Clave del bloqueo consultivo que serializa el aprovisionamiento entre instancias. */
    static final long ADVISORY_LOCK_KEY = 7_311_420_118_001L;
    static final String ADMIN_ROLE = "ADMINISTRADOR";
    static final String EMAIL_VARIABLE = "INITIAL_ADMIN_EMAIL";
    static final String PASSWORD_VARIABLE = "INITIAL_ADMIN_PASSWORD";

    private static final Logger log = LoggerFactory.getLogger(InitialAdminProvisioner.class);

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final PasswordEncoder passwordEncoder;
    private final ConfigurableEnvironment environment;

    public InitialAdminProvisioner(JdbcTemplate jdbcTemplate,
                                   PlatformTransactionManager transactionManager,
                                   PasswordEncoder passwordEncoder,
                                   ConfigurableEnvironment environment) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.passwordEncoder = passwordEncoder;
        this.environment = environment;
    }

    @Override
    public void afterSingletonsInstantiated() {
        transactionTemplate.executeWithoutResult(status -> provision());
    }

    private void provision() {
        jdbcTemplate.queryForList("SELECT pg_advisory_xact_lock(?)", ADVISORY_LOCK_KEY);

        Boolean adminExists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM user_roles WHERE role = ?)", Boolean.class, ADMIN_ROLE);
        if (Boolean.TRUE.equals(adminExists)) {
            log.info("Aprovisionamiento del Administrador inicial omitido: ya existe un Administrador.");
            return;
        }

        String configuredEmail = rawEnvironmentVariable(EMAIL_VARIABLE);
        String configuredPassword = rawEnvironmentVariable(PASSWORD_VARIABLE);
        requireConfigured(configuredEmail, configuredPassword);
        String email = validatedEmail(configuredEmail);
        String password = validatedPassword(configuredPassword);

        Boolean emailTaken = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM users WHERE email = ?)", Boolean.class, email);
        if (Boolean.TRUE.equals(emailTaken)) {
            throw new InitialAdminConfigurationException(
                    "Aprovisionamiento del Administrador inicial: INITIAL_ADMIN_EMAIL corresponde a una cuenta "
                            + "existente sin rol ADMINISTRADOR. La cuenta no se modifica; configure otro correo.");
        }

        UUID userId = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO users (id, email, password_hash) VALUES (?, ?, ?)",
                userId, email, passwordEncoder.encode(password));
        jdbcTemplate.update("INSERT INTO user_roles (user_id, role) VALUES (?, ?)", userId, ADMIN_ROLE);
        log.info("Administrador inicial creado (userId={}).", userId);
    }

    /**
     * Valor literal de la variable de entorno, leído de la fuente {@code systemEnvironment} sin resolver
     * marcadores {@code ${…}}. Devuelve {@code null} si la variable no está definida.
     */
    private String rawEnvironmentVariable(String name) {
        PropertySource<?> source = environment.getPropertySources()
                .get(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        Object value = source == null ? null : source.getProperty(name);
        return value == null ? null : value.toString();
    }

    /** Ambas variables son obligatorias cuando no existe un Administrador; vacías cuentan como ausentes. */
    private static void requireConfigured(String configuredEmail, String configuredPassword) {
        List<String> missing = new ArrayList<>();
        if (configuredEmail == null || configuredEmail.isBlank()) {
            missing.add(EMAIL_VARIABLE);
        }
        if (configuredPassword == null || configuredPassword.isEmpty()) {
            missing.add(PASSWORD_VARIABLE);
        }
        if (!missing.isEmpty()) {
            throw new InitialAdminConfigurationException(
                    "Aprovisionamiento del Administrador inicial: no existe un Administrador y "
                            + (missing.size() == 1 ? "falta " : "faltan ") + String.join(" e ", missing) + ".");
        }
    }

    /** Normaliza el correo y valida su sintaxis con las reglas de registro. */
    private static String validatedEmail(String configuredEmail) {
        String email = CredentialRules.normalizeEmail(configuredEmail);
        if (email == null) {
            throw new InitialAdminConfigurationException(
                    "Aprovisionamiento del Administrador inicial: INITIAL_ADMIN_EMAIL no es un correo válido "
                            + "(una única @, partes local y de dominio no vacías, sin espacios internos, "
                            + "máximo 254 caracteres).");
        }
        return email;
    }

    /** Valida la contraseña tal cual, sin recortarla ni normalizarla, con las reglas de registro. */
    private static String validatedPassword(String configuredPassword) {
        if (!CredentialRules.meetsNewPasswordRules(configuredPassword)) {
            throw new InitialAdminConfigurationException(
                    "Aprovisionamiento del Administrador inicial: INITIAL_ADMIN_PASSWORD no cumple las reglas "
                            + "(mínimo 8 caracteres y máximo 72 bytes UTF-8).");
        }
        return configuredPassword;
    }
}
