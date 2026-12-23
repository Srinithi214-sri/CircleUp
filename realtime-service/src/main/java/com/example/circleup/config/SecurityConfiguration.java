package com.example.circleup.config;

import java.util.UUID;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.web.SecurityFilterChain;

import jakarta.servlet.DispatcherType;

//This service has only two HTTP addresses: /ws (where the WebSocket starts) and /actuator/health.
//
//Why /ws is open: a browser cannot add an Authorization header when it opens a WebSocket.
//So the token travels inside the first STOMP frame (CONNECT) instead, and StompAuthInterceptor checks it
//there, with the same public key and rules as group-service. Nothing can be read or sent before that check.
@Configuration
@EnableWebSecurity
public class SecurityConfiguration {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity httpSecurity) {
        httpSecurity
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/ws").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        //There is nothing else here, so anything else is refused
                        .anyRequest().denyAll());
        return httpSecurity.build();
    }

    //The same extra rule as group-service: reject tokens that do not say which user they belong to.
    //Spring Boot adds this to the JwtDecoder it builds from spring.security.oauth2.resourceserver.jwt.*,
    //next to its own checks (signature and expiry).
    @Bean
    public OAuth2TokenValidator<Jwt> userIdValidator() {
        return new JwtClaimValidator<Object>("userId", SecurityConfiguration::isUuid);
    }

    private static boolean isUuid(Object value) {
        try {
            UUID.fromString(String.valueOf(value));
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
