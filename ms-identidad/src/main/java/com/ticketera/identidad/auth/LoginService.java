package com.ticketera.identidad.auth;

import com.ticketera.identidad.security.JwtIssuer;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
public class LoginService {

    private static final String TOKEN_TYPE = "Bearer";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtIssuer jwtIssuer;
    // Hash de referencia para comparar aunque el correo no exista y no revelar cuentas por tiempo de respuesta.
    private final String dummyPasswordHash;

    public LoginService(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtIssuer jwtIssuer) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtIssuer = jwtIssuer;
        this.dummyPasswordHash = passwordEncoder.encode("identidad-login-dummy-password");
    }

    public LoginResponse login(LoginRequest request) {
        if (request == null) {
            throw new InvalidLoginRequestException();
        }
        String email = CredentialRules.normalizeEmail(request.email());
        String password = request.password();
        if (email == null
                || password == null
                || password.isEmpty()
                || CredentialRules.exceedsMaxPasswordBytes(password)) {
            throw new InvalidLoginRequestException();
        }

        Optional<User> user = userRepository.findByEmail(email);
        String hash = user.map(User::getPasswordHash).orElse(dummyPasswordHash);
        boolean matches = passwordEncoder.matches(password, hash);
        if (user.isEmpty() || !matches) {
            throw new InvalidCredentialsException();
        }

        List<String> roles = user.get().getRoles().stream().map(UserRole::getRole).toList();
        String token = jwtIssuer.issue(user.get().getId().toString(), roles);
        return new LoginResponse(token, TOKEN_TYPE, JwtIssuer.TOKEN_TTL.toSeconds());
    }
}
