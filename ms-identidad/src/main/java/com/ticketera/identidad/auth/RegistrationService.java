package com.ticketera.identidad.auth;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

@Service
public class RegistrationService {

    private static final String CLIENT_ROLE = "CLIENTE";
    /** Nombre que PostgreSQL asigna a la restricción {@code UNIQUE} de {@code users.email} (V1). */
    static final String EMAIL_UNIQUE_CONSTRAINT = "users_email_key";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public RegistrationService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        if (request == null) {
            throw new InvalidRegistrationException();
        }

        String email = normalizeAndValidateEmail(request.email());
        String password = validatePassword(request.password());
        if (userRepository.existsByEmail(email)) {
            throw new EmailAlreadyRegisteredException();
        }

        User user = new User(email, passwordEncoder.encode(password));
        user.addRole(new UserRole(user, CLIENT_ROLE));
        try {
            // saveAndFlush, no save: el flush hace que la violación aparezca aquí y no al confirmar la transacción.
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            if (isEmailUniqueViolation(exception)) {
                throw new EmailAlreadyRegisteredException();
            }
            throw exception;
        }

        return new RegisterResponse(user.getId().toString(), email, List.of(CLIENT_ROLE));
    }

    private static boolean isEmailUniqueViolation(DataIntegrityViolationException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return EMAIL_UNIQUE_CONSTRAINT.equalsIgnoreCase(violation.getConstraintName());
            }
        }
        return false;
    }

    private String normalizeAndValidateEmail(String input) {
        if (input == null) {
            throw new InvalidRegistrationException();
        }

        String email = input.strip().toLowerCase(Locale.ROOT);
        int atIndex = email.indexOf('@');
        if (email.length() > 254
                || atIndex <= 0
                || atIndex != email.lastIndexOf('@')
                || atIndex == email.length() - 1
                || email.codePoints().anyMatch(Character::isWhitespace)) {
            throw new InvalidRegistrationException();
        }
        return email;
    }

    private String validatePassword(String password) {
        if (password == null
                || password.codePointCount(0, password.length()) < 8
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new InvalidRegistrationException();
        }
        return password;
    }
}
