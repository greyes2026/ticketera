package com.ticketera.identidad.auth;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Administración de clientes. La autenticación y el rol ADMINISTRADOR se verifican en la
 * cadena de seguridad, antes de validar parámetros o buscar recursos.
 */
@RestController
@RequestMapping("/api/v1/users")
public class UserAdminController {

    private static final Pattern CANONICAL_UUID =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private final UserAdminService userAdminService;

    public UserAdminController(UserAdminService userAdminService) {
        this.userAdminService = userAdminService;
    }

    @GetMapping
    public UserSummaryResponse search(@RequestParam(name = "email", required = false) String email) {
        return userAdminService.searchClient(email);
    }

    @PutMapping("/{userId}/roles/{role}")
    public UserRolesResponse assignRole(@PathVariable String userId, @PathVariable String role) {
        requireEventOwnerRoute(role);
        return userAdminService.assignEventOwner(parseUserId(userId));
    }

    @DeleteMapping("/{userId}/roles/{role}")
    public UserRolesResponse revokeRole(@PathVariable String userId, @PathVariable String role) {
        requireEventOwnerRoute(role);
        return userAdminService.revokeEventOwner(parseUserId(userId));
    }

    /** No existe una ruta genérica de roles: solo EVENT_OWNER, con coincidencia exacta. */
    private static void requireEventOwnerRoute(String role) {
        if (!UserAdminService.EVENT_OWNER_ROLE.equals(role)) {
            throw new UnknownRoleRouteException();
        }
    }

    private static UUID parseUserId(String userId) {
        if (userId == null || !CANONICAL_UUID.matcher(userId).matches()) {
            throw new InvalidUserRequestException();
        }
        return UUID.fromString(userId);
    }
}
