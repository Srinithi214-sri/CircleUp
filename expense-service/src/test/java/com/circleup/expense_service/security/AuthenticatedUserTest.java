package com.circleup.expense_service.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class AuthenticatedUserTest {

    private static final UUID USER_ID = UUID.fromString("3f2b8c1e-4d5a-4e6f-9a7b-1c2d3e4f5a6b");
    private static final String TOKEN_VALUE = "eyJhbGciOiJSUzI1NiJ9.payload.signature";

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticate() {
        Jwt jwt = Jwt.withTokenValue(TOKEN_VALUE)
                .header("alg", "RS256")
                .subject("member@example.com")
                .claim("userId", USER_ID.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void readsTheUserIdClaim() {
        authenticate();

        assertThat(AuthenticatedUser.currentUserId()).isEqualTo(USER_ID);
    }

    @Test
    void returnsTheOriginalTokenUnchanged() {
        authenticate();

        assertThat(AuthenticatedUser.currentToken()).isEqualTo(TOKEN_VALUE);
    }

    @Test
    void withoutAJwtBothFail() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("someone", "secret"));

        assertThatThrownBy(AuthenticatedUser::currentUserId).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(AuthenticatedUser::currentToken).isInstanceOf(IllegalStateException.class);
    }
}
