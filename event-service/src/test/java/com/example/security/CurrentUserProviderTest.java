package com.example.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.exception.InvalidUserIdentityException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class CurrentUserProviderTest {
    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void extractsConfiguredIdentityClaimFromVerifiedJwtPrincipal() {
        UUID userId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("verified-token")
                .header("alg", "RS256")
                .claim("userId", userId.toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        assertEquals(userId, new CurrentUserProvider("userId").currentUserId());
    }

    @Test
    void rejectsMissingIdentityClaim() {
        Jwt jwt = Jwt.withTokenValue("verified-token")
                .header("alg", "RS256")
                .claim("sub", UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        assertThrows(InvalidUserIdentityException.class,
                () -> new CurrentUserProvider("userId").currentUserId());
    }
}
