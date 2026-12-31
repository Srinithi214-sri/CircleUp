package com.example.chat.security;

import java.util.UUID;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** Extracts identity from Spring Security's verified REST JWT, never from request data. */
@Component
public class CurrentUserProvider {

    public AuthenticatedUser currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            throw new AuthenticationCredentialsNotFoundException("An authenticated JWT is required");
        }

        Jwt jwt = jwtAuthentication.getToken();
        Object value = jwt.getClaims().get("userId");
        try {
            String displayName = extractDisplayName(jwt);
            String role = extractRole(jwt);
            return new AuthenticatedUser(UUID.fromString(String.valueOf(value)), displayName, role, jwt.getTokenValue());
        } catch (IllegalArgumentException exception) {
            throw new AuthenticationCredentialsNotFoundException("JWT is missing a valid userId claim", exception);
        }
    }

    public static String extractDisplayName(Jwt jwt) {
        String name = jwt.getClaimAsString("name");
        if (name != null && !name.isBlank()) {
            return name.trim();
        }
        String subject = jwt.getSubject();
        if (subject != null && !subject.isBlank()) {
            return subject.trim();
        }
        return null;
    }

    public static String extractRole(Jwt jwt) {
        String role = jwt.getClaimAsString("role");
        if (role == null || role.isBlank()) {
            return null;
        }
        String trimmed = role.trim().toUpperCase();
        return trimmed.startsWith("ROLE_") ? trimmed.substring(5) : trimmed;
    }
}
