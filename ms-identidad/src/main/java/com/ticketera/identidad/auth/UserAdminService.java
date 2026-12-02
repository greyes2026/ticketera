package com.ticketera.identidad.auth;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class UserAdminService {

    static final String CLIENT_ROLE = "CLIENTE";
    static final String EVENT_OWNER_ROLE = "EVENT_OWNER";

    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;

    public UserAdminService(UserRepository userRepository, UserRoleRepository userRoleRepository) {
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
    }

    /** Búsqueda exacta por correo normalizado, solo entre cuentas con rol CLIENTE. */
    public UserSummaryResponse searchClient(String rawEmail) {
        String email = CredentialRules.normalizeEmail(rawEmail);
        if (email == null) {
            throw new InvalidUserRequestException();
        }
        User user = userRepository.findByEmail(email).orElseThrow(UserNotFoundException::new);
        List<String> roles = user.getRoles().stream().map(UserRole::getRole).distinct().sorted().toList();
        if (!roles.contains(CLIENT_ROLE)) {
            throw new UserNotFoundException();
        }
        return new UserSummaryResponse(user.getId().toString(), user.getEmail(), roles);
    }

    /** Asigna EVENT_OWNER de forma idempotente; un PUT concurrente no produce error. */
    @Transactional
    public UserRolesResponse assignEventOwner(UUID userId) {
        requireClient(userId);
        userRoleRepository.insertRoleIfAbsent(userId, EVENT_OWNER_ROLE);
        return currentRoles(userId);
    }

    /** Revoca EVENT_OWNER de forma idempotente; borrar cero filas no es un error. */
    @Transactional
    public UserRolesResponse revokeEventOwner(UUID userId) {
        requireClient(userId);
        userRoleRepository.deleteRole(userId, EVENT_OWNER_ROLE);
        return currentRoles(userId);
    }

    private void requireClient(UUID userId) {
        if (!userRoleRepository.findRoleNames(userId).contains(CLIENT_ROLE)) {
            throw new UserNotFoundException();
        }
    }

    /** Lee los roles resultantes con una consulta nueva, sin estado cacheado de JPA. */
    private UserRolesResponse currentRoles(UUID userId) {
        return new UserRolesResponse(userId.toString(), userRoleRepository.findRoleNames(userId));
    }
}
