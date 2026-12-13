package com.ticketera.ventas.config;

import com.ticketera.ventas.security.JwtAuthenticationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.security.PublicKey;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, PublicKey jwtPublicKey)
            throws Exception {

        RequestMatcher jwtScope = new OrRequestMatcher(
                new AntPathRequestMatcher("/api/v1/purchases", "POST"),
                new AntPathRequestMatcher("/api/v1/internal/events/*/sales-close", "POST")
        );

        http
            .csrf(csrf -> csrf.disable())
            .httpBasic(basic -> basic.disable())
            .formLogin(form -> form.disable())
            .sessionManagement(session ->
                    session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(exceptions ->
                    exceptions.authenticationEntryPoint(
                            new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/events/*/availability").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/purchases").hasRole("CLIENTE")
                .requestMatchers(HttpMethod.POST, "/api/v1/internal/events/*/sales-close")
                    .hasAnyRole("EVENT_OWNER", "ADMINISTRADOR")
                .anyRequest().denyAll()
            )
            .addFilterBefore(
                    new JwtAuthenticationFilter(jwtPublicKey, jwtScope),
                    AnonymousAuthenticationFilter.class
            );

        return http.build();
    }
}
