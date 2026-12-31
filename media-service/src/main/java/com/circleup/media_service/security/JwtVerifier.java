package com.circleup.media_service.security;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;

// Checks tokens issued by authentication-service. Holds only the RSA public key,
// so this service can verify tokens but never create them.
@Component
public class JwtVerifier {

    static final String USER_ID_CLAIM = "userId";
    static final String ROLE_CLAIM = "role";

    private final JwtParser parser;

    public JwtVerifier(@Value("${jwt.public-key-path}") String publicKeyPath) {
        this.parser = Jwts.parser()
                .verifyWith(loadPublicKey(Path.of(publicKeyPath)))
                .build();
    }

    /**
     * Verifies the signature (RS256) and expiry, then returns the caller from the claims.
     *
     * @throws JwtException if the token is invalid, expired or missing required claims
     */
    public AuthenticatedUser verify(String token) {
        // Checks the signature against the public key and rejects expired tokens
        Jws<Claims> jws = parser.parseSignedClaims(token);

        // The public key would also accept RS384/RS512/PS*; authentication-service signs with RS256 only
        if (!Jwts.SIG.RS256.getId().equals(jws.getHeader().getAlgorithm())) {
            throw new JwtException("Unexpected signing algorithm");
        }

        Claims claims = jws.getPayload();

        // JJWT accepts tokens without exp; authentication-service always sets it
        if (claims.getExpiration() == null) {
            throw new JwtException("Token has no expiration");
        }

        String email = claims.getSubject();
        if (email == null || email.isBlank()) {
            throw new JwtException("Token has no subject");
        }

        return new AuthenticatedUser(
                parseUserId(claims.get(USER_ID_CLAIM, String.class)),
                email,
                claims.get(ROLE_CLAIM, String.class));
    }

    private static UUID parseUserId(String value) {
        if (value == null) {
            throw new JwtException("Token has no userId");
        }
        try {
            UUID userId = UUID.fromString(value);
            // UUID.fromString also accepts short forms like "1-1-1-1-1"; require the canonical form
            if (!userId.toString().equalsIgnoreCase(value)) {
                throw new JwtException("Invalid userId");
            }
            return userId;
        } catch (IllegalArgumentException e) {
            throw new JwtException("Invalid userId");
        }
    }

    // Reads a PEM "BEGIN PUBLIC KEY" (X.509) file, the same format authentication-service reads
    private static PublicKey loadPublicKey(Path path) {
        try {
            String pem = Files.readString(path)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s", "");

            byte[] keyBytes = Base64.getDecoder().decode(pem);
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(keyBytes));
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot load JWT public key from " + path, e);
        }
    }
}
