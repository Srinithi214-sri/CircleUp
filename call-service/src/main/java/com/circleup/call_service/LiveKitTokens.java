package com.circleup.call_service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

// Creates LiveKit access tokens: JWTs signed with the API secret that let one person into one room.
// The secret stays on the server. See https://docs.livekit.io/home/get-started/authentication/
@Component
public class LiveKitTokens {

    // Only for joining: LiveKit renews it by itself for people who are already in the call
    private static final long VALID_SECONDS = 600;

    private final String url;
    private final String apiKey;
    private final String apiSecret;

    public LiveKitTokens(@Value("${livekit.url}") String url,
                         @Value("${livekit.api-key}") String apiKey,
                         @Value("${livekit.api-secret}") String apiSecret) {
        this.url = url;
        this.apiKey = apiKey;
        this.apiSecret = apiSecret;
    }

    public String url() {
        return url;
    }

    public String create(UUID groupId, UUID userId, String name) {
        if (url.isBlank() || apiKey.isBlank() || apiSecret.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Calls aren't set up yet: LIVEKIT_URL, LIVEKIT_API_KEY and LIVEKIT_API_SECRET are needed in .env");
        }
        return sign(userId.toString(), name, Map.of("roomJoin", true, "room", room(groupId)));
    }

    /** For this service itself: lets it ask LiveKit who is in the circle's room. */
    public String createForServer(UUID groupId) {
        return sign("call-service", "call-service", Map.of("roomAdmin", true, "room", room(groupId)));
    }

    public static String room(UUID groupId) {
        return "circle-" + groupId;
    }

    private String sign(String subject, String name, Map<String, Object> video) {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(apiKey)
                .subject(subject)
                .claim("name", name)
                .notBeforeTime(Date.from(now.minusSeconds(10)))
                .expirationTime(Date.from(now.plusSeconds(VALID_SECONDS)))
                .claim("video", video)
                .build();
        try {
            SignedJWT token = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            token.sign(new MACSigner(apiSecret.getBytes(StandardCharsets.UTF_8)));
            return token.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign a LiveKit token", e);
        }
    }
}
