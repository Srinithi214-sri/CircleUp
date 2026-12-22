package com.example.security;

import com.example.exception.InvalidUserIdentityException;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class CurrentUserProvider {
    private final String userIdClaim;

    public CurrentUserProvider(@Value("${security.jwt.user-id-claim:userId}") String userIdClaim) {
        this.userIdClaim = userIdClaim;
    }

    public UUID currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            throw new InvalidUserIdentityException("Authenticated JWT does not contain a usable user identity");
        }
        Object claim = jwtAuthentication.getToken().getClaims().get(userIdClaim);
        if (claim == null) {
            throw new InvalidUserIdentityException("JWT is missing the configured user ID claim");
        }
        try {
            return UUID.fromString(claim.toString());
        } catch (IllegalArgumentException exception) {
            throw new InvalidUserIdentityException("JWT user ID claim is not a UUID");
        }
    }
}
