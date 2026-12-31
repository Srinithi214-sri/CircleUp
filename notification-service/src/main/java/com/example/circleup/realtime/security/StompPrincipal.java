package com.example.circleup.realtime.security;

import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

//Who is on the other end of one WebSocket connection, set once their token has been checked on CONNECT.
//
//getName() is the user's id. Spring uses that name for "user destinations": a message sent to
//user 1234's /queue/updates reaches every connection whose principal is named 1234.
//
//The token is kept (in memory only) because group-service's IsMember wants the user's own token,
//the same way the other services forward it.
public record StompPrincipal(UUID userId, String token, Instant expiresAt) implements Principal {

    @Override
    public String getName() {
        return userId.toString();
    }

    //A record prints every field by default: never let the token end up in a log
    @Override
    public String toString() {
        return "StompPrincipal[userId=" + userId + "]";
    }
}
