package com.circleup.call_service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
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
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

// Creates LiveKit access tokens: JWTs signed with the API secret that let one person into one room.
@Component
public class LiveKitTokens {

    // Only used to connect: someone who is in a call stays in it, and can reconnect. Short, so that a person
    // who was taken out cannot use it to come back.
    static final Duration VALID_FOR = Duration.ofMinutes(2);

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

    /** 503 when the LiveKit settings are missing. */
    public void requireSetUp() {
        if (url.isBlank() || apiKey.isBlank() || apiSecret.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Calls aren't set up yet: LIVEKIT_URL, LIVEKIT_API_KEY and LIVEKIT_API_SECRET are needed in .env");
        }
    }

    public String createForRoom(String roomName, UUID userId, String name) {
        requireSetUp();
        return sign(userId.toString(), name, Map.of("roomJoin", true, "room", roomName));
    }

    /** For asking who is in a room, and taking people out of it. */
    public String createForServerRoom(String roomName) {
        return sign("call-service", "call-service", Map.of("roomAdmin", true, "room", roomName));
    }

    /** LiveKit wants the permission to make rooms for deleting them. */
    public String createForClosingRooms() {
        return sign("call-service", "call-service", Map.of("roomCreate", true));
    }

    /**
     * Checks a webhook: its Authorization header is a JWT made with our API secret, which holds the SHA-256 of
     * the body. So nobody else can send one, or change what is in it.
     */
    public boolean signedByLiveKit(String signature, byte[] body) {
        if (signature == null || apiKey.isBlank() || apiSecret.isBlank()) {
            return false;
        }
        try {
            SignedJWT token = SignedJWT.parse(signature.replaceFirst("^Bearer ", ""));
            JWTClaimsSet claims = token.getJWTClaimsSet();
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(body);
            return token.verify(new MACVerifier(apiSecret.getBytes(StandardCharsets.UTF_8)))
                    && apiKey.equals(claims.getIssuer())
                    && claims.getExpirationTime() != null
                    && claims.getExpirationTime().toInstant().plusSeconds(10).isAfter(Instant.now())
                    && claims.getStringClaim("sha256") != null
                    && MessageDigest.isEqual(hash, Base64.getDecoder().decode(claims.getStringClaim("sha256")));
        } catch (ParseException | JOSEException | IllegalArgumentException e) {
            return false;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private String sign(String subject, String name, Map<String, Object> video) {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(apiKey)
                .subject(subject)
                .claim("name", name)
                .notBeforeTime(Date.from(now.minusSeconds(10)))
                .expirationTime(Date.from(now.plus(VALID_FOR)))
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
