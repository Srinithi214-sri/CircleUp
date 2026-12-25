package com.circleup.media_service.security;

import java.security.Principal;
import java.util.UUID;

/**
 * The caller of the current request, taken from a verified JWT.
 * Set as the principal of the Spring Security authentication; its name is the userId.
 *
 * @param userId the {@code userId} claim
 * @param email  the {@code sub} claim
 * @param role   the {@code role} claim, without the {@code ROLE_} prefix; may be null
 */
public record AuthenticatedUser(UUID userId, String email, String role) implements Principal {

    @Override
    public String getName() {
        return userId.toString();
    }
}
