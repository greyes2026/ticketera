package com.ticketera.identidad.auth;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class RegistrationService {

    private static final String CLIENT_ROLE = "CLIENTE";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public RegistrationService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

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
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            throw new EmailAlreadyRegisteredException();
        }

        return new RegisterResponse(user.getId().toString(), email, List.of(CLIENT_ROLE));
    }

    private String normalizeAndValidateEmail(String input) {
        String email = CredentialRules.normalizeEmail(input);
        if (email == null) {
            throw new InvalidRegistrationException();
        }
        return email;
    }

    private String validatePassword(String password) {
        if (password == null
                || password.codePointCount(0, password.length()) < 8
                || CredentialRules.exceedsMaxPasswordBytes(password)) {
            throw new InvalidRegistrationException();
        }
        return password;
    }
}
