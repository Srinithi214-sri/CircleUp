package com.example.chat.security;

import java.security.Principal;
import java.util.UUID;

/** Carries the verified identity, display name, platform role, and bearer token to downstream checks. */
public record AuthenticatedUser(UUID userId, String displayName, String role, String accessToken) implements Principal {

    public AuthenticatedUser(UUID userId, String accessToken) {
        this(userId, null, null, accessToken);
    }

    public AuthenticatedUser(UUID userId, String displayName, String accessToken) {
        this(userId, displayName, null, accessToken);
    }

    @Override
    public String getName() {
        return userId.toString();
    }

    public String resolvedDisplayName() {
        if (displayName != null && !displayName.isBlank()) {
            return displayName.trim();
        }
        return null;
    }

    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(role);
    }
}
