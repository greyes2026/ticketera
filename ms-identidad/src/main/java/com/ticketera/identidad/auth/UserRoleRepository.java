package com.ticketera.identidad.auth;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/**
 * Operaciones de roles en SQL nativo para garantizar idempotencia bajo concurrencia:
 * el INSERT no falla ante un duplicado (ON CONFLICT DO NOTHING), el DELETE tolera cero filas
 * y la lectura consulta la base sin reutilizar entidades cacheadas por JPA.
 */
public interface UserRoleRepository extends Repository<UserRole, UUID> {

    @Query(value = "SELECT role FROM user_roles WHERE user_id = :userId ORDER BY role", nativeQuery = true)
    List<String> findRoleNames(@Param("userId") UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "INSERT INTO user_roles (user_id, role) VALUES (:userId, :role) "
            + "ON CONFLICT (user_id, role) DO NOTHING", nativeQuery = true)
    int insertRoleIfAbsent(@Param("userId") UUID userId, @Param("role") String role);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM user_roles WHERE user_id = :userId AND role = :role", nativeQuery = true)
    int deleteRole(@Param("userId") UUID userId, @Param("role") String role);
}
