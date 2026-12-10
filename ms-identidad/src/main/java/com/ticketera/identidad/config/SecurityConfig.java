package com.ticketera.identidad.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.identidad.security.ApiAccessDeniedHandler;
import com.ticketera.identidad.security.ApiAuthenticationEntryPoint;
import com.ticketera.identidad.security.JwtAuthenticationFilter;
import com.ticketera.identidad.security.PublicEndpoints;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.Http403ForbiddenEntryPoint;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.security.PublicKey;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, PublicKey jwtPublicKey,
                                                   ObjectMapper objectMapper,
                                                   PublicEndpoints publicEndpoints) throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        // Rutas públicas compartidas con la auditoría (authenticationResult = NOT_REQUIRED).
        RequestMatcher register = publicEndpoints.register();
        RequestMatcher login = publicEndpoints.login();
        RequestMatcher users = paths.matcher("/api/v1/users/**");
        // Únicos cambios de estado exentos de CSRF fuera de registro y login: PUT y DELETE de roles,
        // que solo se autentican con Bearer (sin sesión ni cookies).
        RequestMatcher assignRole = paths.matcher(HttpMethod.PUT, "/api/v1/users/*/roles/*");
        RequestMatcher revokeRole = paths.matcher(HttpMethod.DELETE, "/api/v1/users/*/roles/*");

        http
                .csrf(csrf -> csrf.ignoringRequestMatchers(register, login, assignRole, revokeRole))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // El contexto de seguridad nunca se lee ni se guarda en la sesión HTTP.
                .securityContext(context -> context
                        .securityContextRepository(new RequestAttributeSecurityContextRepository()))
                .requestCache(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                // Bearer solo se acepta en /api/v1/users/**: el mismo matcher que usa la autorización.
                .addFilterBefore(new JwtAuthenticationFilter(jwtPublicKey, users), AnonymousAuthenticationFilter.class)
                // 401/403 contractuales solo en /api/v1/users/**; el resto conserva los manejadores
                // por defecto, sin alterar el comportamiento global de rutas inexistentes.
                .exceptionHandling(exceptions -> exceptions
                        .defaultAuthenticationEntryPointFor(new ApiAuthenticationEntryPoint(objectMapper), users)
                        .defaultAuthenticationEntryPointFor(new Http403ForbiddenEntryPoint(), AnyRequestMatcher.INSTANCE)
                        .defaultAccessDeniedHandlerFor(new ApiAccessDeniedHandler(objectMapper), users)
                        .defaultAccessDeniedHandlerFor(new AccessDeniedHandlerImpl(), AnyRequestMatcher.INSTANCE))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(register, login).permitAll()
                        .requestMatchers(users).hasRole("ADMINISTRADOR")
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .anyRequest().authenticated());
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
