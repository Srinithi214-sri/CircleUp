package com.circleup.media_service.controller;

// Gets the raw JWT from the Authorization header, to forward it to group-service.
// JwtAuthenticationFilter only authenticates "Bearer <token>" headers, so on an authenticated
// request the prefix is always there.
final class BearerTokens {

    private static final String BEARER_PREFIX = "Bearer ";

    private BearerTokens() {
    }

    static String from(String authorizationHeader) {
        return authorizationHeader.substring(BEARER_PREFIX.length()).trim();
    }
}
