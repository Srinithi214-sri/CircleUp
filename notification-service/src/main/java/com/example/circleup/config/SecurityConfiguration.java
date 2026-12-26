package com.example.circleup.config;

import java.util.UUID;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.web.SecurityFilterChain;

import jakarta.servlet.DispatcherType;

//Every REST request needs "Authorization: Bearer <token>", with a token from authentication-service's /users/login.
//Spring Boot applies the same token check to gRPC calls by itself.
//The WebSocket at /notification/ws is the exception, see below.
@Configuration
@EnableWebSecurity
public class SecurityConfiguration {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity httpSecurity) {
        httpSecurity
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        //Without this, our 404 errors would reach the client as 401
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        //Browsers cannot add an Authorization header when they open a WebSocket, so the
                        //handshake is let through here, and realtime/security/StompAuthInterceptor checks
                        //the same token in the first STOMP frame (CONNECT) instead.
                        .requestMatchers("/notification/ws").permitAll()
                        //For Docker's healthcheck; it says only UP or DOWN
                        .requestMatchers("/actuator/health/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()));
        return httpSecurity.build();
    }

    //Also reject tokens that do not say which user they belong to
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
