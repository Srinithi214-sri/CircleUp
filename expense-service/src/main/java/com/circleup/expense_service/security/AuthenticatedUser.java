package com.circleup.expense_service.security;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.circleup.expense_service.config.SecurityConfiguration;

// Reads the caller's user ID from the validated JWT of the current request.
public final class AuthenticatedUser {

    private AuthenticatedUser() {
    }

    public static UUID currentUserId() {
        return UUID.fromString(jwt().getClaimAsString(SecurityConfiguration.USER_ID_CLAIM));
    }

    // The name authentication-service put in the token, used in notification messages
    public static String currentUserName() {
        String name = jwt().getClaimAsString("name");
        return name == null || name.isBlank() ? "Someone" : name;
    }

    // The token itself, sent along with our gRPC calls so the other services know who is asking
    public static String currentToken() {
        return jwt().getTokenValue();
    }

    private static Jwt jwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            throw new IllegalStateException("No authenticated JWT for the current request");
        }

        return jwtAuthentication.getToken();
    }
}
