package com.circleup.expense_service.security;

import java.util.Objects;
import java.util.UUID;

/**
 * Who is making the current request: their user ID from the validated JWT, and the original
 * token, which is forwarded to group-service.
 */
public record Caller(UUID userId, String token) {

    public Caller {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(token, "token");
    }

    // Never print the token, e.g. in logs or assertion messages
    @Override
    public String toString() {
        return "Caller[userId=" + userId + ", token=<hidden>]";
    }
}
