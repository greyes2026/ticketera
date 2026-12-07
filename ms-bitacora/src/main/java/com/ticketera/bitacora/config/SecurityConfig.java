package com.ticketera.bitacora.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.bitacora.security.ApiAccessDeniedHandler;
import com.ticketera.bitacora.security.ApiAuthenticationEntryPoint;
import com.ticketera.bitacora.security.JwtAuthenticationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.http.HttpMethod;

import java.security.PublicKey;

/**
 * Cadena de seguridad de Bitácora: sin sesión, sin HTTP Basic ni formulario, autenticación solo con JWT RS256
 * (tarea 4.3). Bitácora no tiene rutas públicas: todas exigen un JWT válido (si no, 401 UNAUTHORIZED) y la
 * consulta administrativa exige además el rol {@code ADMINISTRADOR} (si no, 403 FORBIDDEN).
 */
@Configuration
public class SecurityConfig {

    public static final String AUDIT_LOGS_PATH = "/api/v1/admin/audit-logs";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, PublicKey jwtPublicKey,
                                                   ObjectMapper objectMapper) throws Exception {
        http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(context -> context
                        .securityContextRepository(new RequestAttributeSecurityContextRepository()))
                .requestCache(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .addFilterBefore(new JwtAuthenticationFilter(jwtPublicKey), AnonymousAuthenticationFilter.class)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(new ApiAuthenticationEntryPoint(objectMapper))
                        .accessDeniedHandler(new ApiAccessDeniedHandler(objectMapper)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(AUDIT_LOGS_PATH).hasRole("ADMINISTRADOR")
                        .anyRequest().authenticated());
        return http.build();
    }

    /** Sin usuarios locales: evita el usuario con contraseña generada que Spring Boot crea por defecto. */
    @Bean
    public UserDetailsService noLocalUsers() {
        return new InMemoryUserDetailsManager();
    }
}
