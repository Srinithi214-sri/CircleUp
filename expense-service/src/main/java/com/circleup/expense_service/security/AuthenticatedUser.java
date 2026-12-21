package com.circleup.expense_service.security;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.circleup.expense_service.config.SecurityConfiguration;

// Reads the caller's user ID from the validated JWT of the current request.
public final class AuthenticatedUser {

    private AuthenticatedUser() {
    }

    public static UUID currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            throw new IllegalStateException("No authenticated JWT for the current request");
        }

        return UUID.fromString(
                jwtAuthentication.getToken().getClaimAsString(SecurityConfiguration.USER_ID_CLAIM));
    }
}
