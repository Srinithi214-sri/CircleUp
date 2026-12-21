package com.example.circleup.config;

import java.util.UUID;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

//The user whose token came with the current REST request or gRPC call
public final class CurrentUser {

    private CurrentUser() {
    }

    //SecurityConfiguration has already checked that this is a UUID
    public static UUID id() {
        return UUID.fromString(jwt().getClaimAsString("userId"));
    }

    public static String token() {
        return jwt().getTokenValue();
    }

    private static Jwt jwt() {
        return (Jwt) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
