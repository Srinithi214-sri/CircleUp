package com.circleup.location_service.controller;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import com.circleup.location_service.config.SecurityConfig;
import com.circleup.location_service.exception.AuthenticationRequiredException;

/**
 * The caller of the current request, from the JWT that SecurityConfig has already validated.
 * The user ID comes only from the token's "userId" claim: never from "sub", a request body,
 * a query parameter or a header such as one set by the gateway.
 */
@Component
public class CurrentUserProvider {

    /** The caller's user ID. */
    public UUID requireUserId() {
        Object userId = currentJwt().getClaims().get(SecurityConfig.USER_ID_CLAIM);
        if (!SecurityConfig.isUuid(userId)) {
            throw new AuthenticationRequiredException("The token has no valid userId");
        }
        return UUID.fromString((String) userId);
    }

    /** The caller's original token, to forward to group-service. Never log it. */
    public String requireToken() {
        return currentJwt().getTokenValue();
    }

    private static Jwt currentJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuthentication) {
            return jwtAuthentication.getToken();
        }
        throw new AuthenticationRequiredException("Authentication required");
    }
}
