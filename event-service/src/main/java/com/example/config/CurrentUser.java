package com.example.config;

import java.util.UUID;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

// The user whose token came with the current request
public final class CurrentUser {

    private CurrentUser() {
    }

    // SecurityConfiguration has already checked that this is a UUID
    public static UUID id() {
        return UUID.fromString(jwt().getClaimAsString("userId"));
    }

    // The name authentication-service put in the token, used in notification messages
    public static String name() {
        String name = jwt().getClaimAsString("name");
        return name == null || name.isBlank() ? "Someone" : name;
    }

    // Sent along with our gRPC calls, so the other services know who is asking
    public static String token() {
        return jwt().getTokenValue();
    }

    private static Jwt jwt() {
        return (Jwt) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
