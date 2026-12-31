package com.circleup.expense_service.security;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.circleup.expense_service.config.SecurityConfiguration;

// Reads the caller's identity from the validated JWT of the current request.
public final class AuthenticatedUser {

    private AuthenticatedUser() {
    }

    /** The caller of the current request: user ID and original token. */
    public static Caller current() {
        return new Caller(currentUserId(), currentToken());
    }

    public static UUID currentUserId() {
        return UUID.fromString(
                currentJwt().getToken().getClaimAsString(SecurityConfiguration.USER_ID_CLAIM));
    }

    /**
     * The caller's original token, to forward to group-service so it can apply its own rules
     * to the same user. Never log it.
     */
    public static String currentToken() {
        return currentJwt().getToken().getTokenValue();
    }

    private static JwtAuthenticationToken currentJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            throw new IllegalStateException("No authenticated JWT for the current request");
        }
        return jwtAuthentication;
    }
}
